package com.mln.tongji_canvas.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

enum class SignStatus { SUCCESS, ALREADY_SIGNED, NOT_ENROLLED, QR_EXPIRED, CREDENTIAL_EXPIRED, NETWORK_ERROR, FAILED }

data class SignResult(
    val status: SignStatus,
    val message: String,
    val httpCode: Int? = null,
    val elapsedMs: Long = 0,
    val courseName: String? = null,
    val html: String? = null
) {
    val signed: Boolean get() = status == SignStatus.SUCCESS || status == SignStatus.ALREADY_SIGNED
    val retryable: Boolean get() = status == SignStatus.FAILED || status == SignStatus.QR_EXPIRED || status == SignStatus.NETWORK_ERROR
}

object SignInClient {
    private val client = OkHttpClient.Builder().followRedirects(false).build()
    private val sessionCookie = Regex("(?:^|;)\\s*_canvas_middle_session=([^;\\s]+)")
    private val failure = Regex("签到失败\\s*[:：]\\s*([^\\s<]+)")

    suspend fun sign(session: UserSession, url: String): SignResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        fun result(status: SignStatus, message: String, code: Int? = null, course: String? = null) =
            SignResult(status, message, code, (System.nanoTime() - started) / 1_000_000, course)
        val target = url.toHttpUrlOrNull()
            ?: return@withContext result(SignStatus.FAILED, "二维码内容不是有效的网址，未发送请求")
        // 签到路径和参数由二维码决定，账号 Cookie 只允许发往 Canvas 原站。
        if (!target.isHttps || target.host != "canvas.tongji.edu.cn" || target.port != 443) {
            return@withContext result(SignStatus.FAILED, "非 Canvas 地址，未发送请求")
        }
        val raw = session.accessToken?.removePrefix("Cookie:")?.trim().orEmpty()
        val cookie = sessionCookie.find(raw)?.groupValues?.get(1)
            ?: raw.takeIf { it.isNotBlank() && '=' !in it && ';' !in it }
            ?: return@withContext result(SignStatus.CREDENTIAL_EXPIRED, "账号缺少 Canvas 登录凭据")
        val request = Request.Builder()
            .url(target)
            .header("Cookie", "_canvas_middle_session=$cookie")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val html = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext when (response.code) {
                        in 300..399 -> result(SignStatus.FAILED, "服务器返回重定向，未跟随跳转，请检查登录状态或重新扫码", response.code)
                        401, 403 -> result(SignStatus.CREDENTIAL_EXPIRED, "登录已失效或无权访问，请检查账号", response.code)
                        else -> result(SignStatus.FAILED, "HTTP ${response.code} ${response.message}".trim(), response.code)
                    }.copy(html = html)
                }
                val text = html
                    .replace(Regex("<[^>]+>"), " ")
                    .replace("&nbsp;", " ")
                val course = Regex("签到课程\\s*[:：]\\s*([^\\s]+)")
                    .find(text)?.groupValues?.get(1)?.takeIf { it != "无" }
                when {
                    listOf("已签过", "已签到过", "已经签到", "重复签到").any(text::contains) ->
                        result(SignStatus.ALREADY_SIGNED, "已签到过", response.code, course)
                    text.contains("二维码过期") || text.contains("二维码已失效") ->
                        result(SignStatus.QR_EXPIRED, "二维码已过期，请重新扫码", response.code, course)
                    text.contains("签到超时") ->
                        result(SignStatus.FAILED, "签到超时", response.code, course)
                    text.contains("未加入此课程") ->
                        result(SignStatus.NOT_ENROLLED, "未加入此课程", response.code, course)
                    text.contains("未知错误") ->
                        result(SignStatus.FAILED, "未知错误", response.code, course)
                    text.contains("签到失败") ->
                        result(SignStatus.FAILED, failure.find(text)?.groupValues?.get(1) ?: "签到失败", response.code, course)
                    text.contains("签到成功") -> result(SignStatus.SUCCESS, "签到成功", response.code, course)
                    else -> result(SignStatus.FAILED, "未识别的签到结果", response.code, course)
                }.copy(html = html)
            }
        } catch (e: IOException) {
            val reason = when (e) {
                is java.net.UnknownHostException -> "无法解析服务器地址"
                is java.net.SocketTimeoutException -> "网络请求超时"
                is javax.net.ssl.SSLException -> "HTTPS 安全连接失败"
                else -> "网络请求失败（${e.javaClass.simpleName}）"
            }
            result(SignStatus.NETWORK_ERROR, reason)
        }
    }
}
