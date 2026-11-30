package com.usages.app.provider.antigravity

import com.usages.app.core.model.QuotaException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class AntigravityOAuthSession(
    val authUrl: String,
    val redirectUri: String,
    val codeVerifier: String,
    val state: String,
    val port: Int
)

class ActiveAntigravityOAuthSession(
    val session: AntigravityOAuthSession,
    private val serverSocket: ServerSocket
) {
    fun close() {
        runCatching { serverSocket.close() }
    }

    internal fun rawSocket(): ServerSocket = serverSocket
}

data class AntigravityOAuthResult(
    val credentialJson: String,
    val email: String?
)

/**
 * Implements Google OAuth 2.0 Authorization Code flow with PKCE (S256) and a temporary
 * loopback HTTP callback listener (`http://localhost:51121/oauth-callback`, falling back to
 * an ephemeral port if busy).
 *
 * Uses the system browser (required by Google's OAuth policy, since WebView is blocked with
 * `disallowed_useragent`) and exchanges the authorization code over the user's configured
 * proxy route (e.g. bundled sing-box node).
 */
object AntigravityOAuthManager {

    private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val USERINFO_URL = "https://www.googleapis.com/oauth2/v1/userinfo?alt=json"
    private const val PREFERRED_PORT = 51121
    private const val CALLBACK_PATH = "/oauth-callback"

    private val SCOPES = listOf(
        "https://www.googleapis.com/auth/cloud-platform",
        "https://www.googleapis.com/auth/userinfo.email",
        "https://www.googleapis.com/auth/userinfo.profile",
        "https://www.googleapis.com/auth/cclog",
        "https://www.googleapis.com/auth/experimentsandconfigs"
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    fun startSession(): ActiveAntigravityOAuthSession {
        val loopback = InetAddress.getByName("127.0.0.1")
        val socket = runCatching {
            ServerSocket(PREFERRED_PORT, 4, loopback)
        }.getOrElse {
            ServerSocket(0, 4, loopback)
        }
        val port = socket.localPort
        val redirectUri = "http://localhost:$port$CALLBACK_PATH"
        val verifier = randomHex(32)
        val challenge = sha256Base64Url(verifier)
        val state = randomHex(16)
        val authUrl = buildAuthUrl(
            redirectUri = redirectUri,
            codeChallenge = challenge,
            state = state
        )
        return ActiveAntigravityOAuthSession(
            session = AntigravityOAuthSession(
                authUrl = authUrl,
                redirectUri = redirectUri,
                codeVerifier = verifier,
                state = state,
                port = port
            ),
            serverSocket = socket
        )
    }

    internal fun buildAuthUrl(
        redirectUri: String,
        codeChallenge: String,
        state: String
    ): String {
        val params = linkedMapOf(
            "client_id" to AntigravityProvider.DEFAULT_CLIENT_ID,
            "response_type" to "code",
            "redirect_uri" to redirectUri,
            "scope" to SCOPES.joinToString(" "),
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "state" to state,
            "access_type" to "offline",
            "prompt" to "consent"
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        return "$AUTH_URL?$query"
    }

    /**
     * Waits on the local loopback ServerSocket until Google redirects the browser to
     * `/oauth-callback?code=...&state=...`. Ignores unrelated browser requests like `/favicon.ico`.
     */
    suspend fun awaitCallbackCode(
        activeSession: ActiveAntigravityOAuthSession,
        timeoutMs: Long = 180_000L
    ): String = withContext(Dispatchers.IO) {
        val server = activeSession.rawSocket()
        val deadline = System.currentTimeMillis() + timeoutMs
        server.soTimeout = 2_000

        while (System.currentTimeMillis() < deadline && !server.isClosed) {
            currentCoroutineContext().ensureActive()
            val client = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (e: Exception) {
                if (server.isClosed) throw QuotaException.AuthExpired("已取消网页登录")
                throw e
            }

            client.use { sock ->
                sock.soTimeout = 3_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val requestLine = reader.readLine().orEmpty()
                // Drain remaining HTTP headers
                while (true) {
                    val headerLine = reader.readLine() ?: break
                    if (headerLine.isEmpty()) break
                }

                val pathAndQuery = requestLine.split(" ").getOrNull(1).orEmpty()
                val path = pathAndQuery.substringBefore("?")
                if (path != CALLBACK_PATH) {
                    writeHttpResponse(
                        sock,
                        status = "404 Not Found",
                        title = "Not Found",
                        message = "Waiting for OAuth callback."
                    )
                    return@use
                }

                val query = pathAndQuery.substringAfter("?", "")
                val params = parseQueryParams(query)
                val error = params["error"]
                if (!error.isNullOrBlank()) {
                    val desc = params["error_description"] ?: error
                    writeHttpResponse(
                        sock,
                        status = "400 Bad Request",
                        title = "授权未完成",
                        message = "Google 返回错误：$desc，请切回 Usages App 重试。"
                    )
                    throw QuotaException.AuthExpired("Google 授权失败: $desc")
                }

                val receivedState = params["state"]
                if (receivedState != activeSession.session.state) {
                    writeHttpResponse(
                        sock,
                        status = "400 Bad Request",
                        title = "安全校验失败",
                        message = "State 参数不匹配，请切回 Usages App 重新发起登录。"
                    )
                    throw QuotaException.AuthExpired("OAuth state 校验失败，请重试")
                }

                val code = params["code"]?.takeIf { it.isNotBlank() }
                if (code == null) {
                    writeHttpResponse(
                        sock,
                        status = "400 Bad Request",
                        title = "缺少授权码",
                        message = "未在回调参数中找到 code，请切回 Usages App 重试。"
                    )
                    throw QuotaException.AuthExpired("回调中缺少授权码 code")
                }

                writeHttpResponse(
                    sock,
                    status = "200 OK",
                    title = "✓ Google 授权成功",
                    message = "已收到 Antigravity 授权，请切回 Usages App 查看额度。"
                )
                return@withContext code
            }
        }

        throw QuotaException.AuthExpired("等待浏览器授权超时，你也可以将回调链接粘贴到下方手动完成")
    }

    /**
     * Extracts the OAuth authorization code from either a full callback URL
     * (`http://localhost:51121/oauth-callback?code=...&state=...`) or a bare code string.
     */
    fun extractCodeFromManualInput(rawInput: String, expectedState: String? = null): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            throw QuotaException.AuthExpired("请粘贴回调链接或授权码")
        }
        if (trimmed.contains("code=")) {
            val query = trimmed.substringAfter("?", trimmed).substringBefore("#")
            val params = parseQueryParams(query)
            val err = params["error"]
            if (!err.isNullOrBlank()) {
                throw QuotaException.AuthExpired("Google 授权失败: ${params["error_description"] ?: err}")
            }
            val receivedState = params["state"]
            if (!expectedState.isNullOrBlank() && !receivedState.isNullOrBlank() && receivedState != expectedState) {
                throw QuotaException.AuthExpired("回调链接的 state 与本次登录会话不匹配，请重新发起网页登录")
            }
            return params["code"]?.takeIf { it.isNotBlank() }
                ?: throw QuotaException.AuthExpired("回调链接中未找到有效的 code 参数")
        }
        return trimmed
    }

    suspend fun exchangeCodeForCredential(
        code: String,
        session: AntigravityOAuthSession,
        client: OkHttpClient
    ): AntigravityOAuthResult = withContext(Dispatchers.IO) {
        val formBody = FormBody.Builder()
            .add("client_id", AntigravityProvider.DEFAULT_CLIENT_ID)
            .add("client_secret", AntigravityProvider.DEFAULT_CLIENT_SECRET)
            .add("code", code)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", session.redirectUri)
            .add("code_verifier", session.codeVerifier)
            .build()

        val tokenReq = Request.Builder()
            .url(AntigravityProvider.GOOGLE_TOKEN_ENDPOINT)
            .post(formBody)
            .header("Accept", "application/json")
            .build()

        val tokenObj = client.newCall(tokenReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val detail = runCatching {
                    val err = json.parseToJsonElement(body).jsonObject
                    listOfNotNull(
                        (err["error"] as? JsonPrimitive)?.contentOrNull,
                        (err["error_description"] as? JsonPrimitive)?.contentOrNull
                    ).joinToString(": ")
                }.getOrNull().orEmpty()
                val suffix = if (detail.isNotBlank()) " - $detail" else ""
                throw QuotaException.AuthExpired("换取 Google Token 失败 (HTTP ${resp.code}$suffix)")
            }
            json.parseToJsonElement(body).jsonObject
        }

        val accessToken = (tokenObj["access_token"] as? JsonPrimitive)?.contentOrNull
            ?: throw QuotaException.AuthExpired("Google Token 响应中缺少 access_token")
        val refreshToken = (tokenObj["refresh_token"] as? JsonPrimitive)?.contentOrNull

        val email = fetchUserEmail(accessToken, client)

        val credJson = buildJsonObject {
            if (!refreshToken.isNullOrBlank()) put("refresh_token", refreshToken)
            put("access_token", accessToken)
            put("client_id", AntigravityProvider.DEFAULT_CLIENT_ID)
            put("client_secret", AntigravityProvider.DEFAULT_CLIENT_SECRET)
            if (!email.isNullOrBlank()) put("email", email)
        }.toString()

        AntigravityOAuthResult(
            credentialJson = credJson,
            email = email
        )
    }

    private fun fetchUserEmail(accessToken: String, client: OkHttpClient): String? = runCatching {
        val req = Request.Builder()
            .url(USERINFO_URL)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            (obj["email"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun writeHttpResponse(
        socket: java.net.Socket,
        status: String,
        title: String,
        message: String
    ) {
        val safeTitle = escapeHtml(title)
        val safeMessage = escapeHtml(message)
        val html = """
            <!doctype html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>$safeTitle</title>
              <style>
                body { margin:0; font-family:-apple-system,BlinkMacSystemFont,sans-serif; background:#121116; color:#f3f2f7; display:flex; min-height:100vh; align-items:center; justify-content:center; padding:24px; box-sizing:border-box; }
                .card { max-width:420px; width:100%; background:#1d1b24; border:1px solid #302c3d; border-radius:16px; padding:28px; text-align:center; }
                h1 { font-size:20px; margin:0 0 12px; color:#a7f3d0; }
                p { font-size:14px; line-height:1.6; color:#c8c5d6; margin:0; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>$safeTitle</h1>
                <p>$safeMessage</p>
              </div>
            </body>
            </html>
        """.trimIndent()
        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.UTF_8)

        runCatching {
            val out = socket.getOutputStream()
            out.write(header)
            out.write(bodyBytes)
            out.flush()
        }
    }

    internal fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                k to v
            }
        }.toMap()
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    internal fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    internal fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
