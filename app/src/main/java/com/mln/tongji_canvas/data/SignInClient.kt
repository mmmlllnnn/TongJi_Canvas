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

    private val coursePattern = Regex("签到课程\\s*[:：]\\s*([^\\s]+)")

    fun validTarget(url: String): Boolean {
        val target = url.toHttpUrlOrNull() ?: return false
        return target.scheme == "https" && target.host == "canvas.tongji.edu.cn" &&
            (target.encodedPath == "/lms/mobile/forscan" || target.encodedPath == "/lms/mobile/forscan/") &&
            !target.queryParameter("courseCode").isNullOrBlank() &&
            !target.queryParameter("rollCallToken").isNullOrBlank()
    }

    fun extractSessionCookie(rawAccessToken: String?): String? {
        val raw = rawAccessToken?.removePrefix("Cookie:")?.trim().orEmpty()
        return sessionCookie.find(raw)?.groupValues?.get(1)
            ?: raw.takeIf { it.isNotBlank() && '=' !in it && ';' !in it }
    }

    fun classifyVisibleText(text: String, httpCode: Int?): SignResult {
        val course = coursePattern.find(text)?.groupValues?.get(1)?.takeIf { it != "无" }
        return when {
            listOf("已签过", "已签到过", "已经签到", "重复签到").any(text::contains) ->
                SignResult(SignStatus.ALREADY_SIGNED, "已签到过", httpCode, courseName = course)
            listOf("二维码已过期", "二维码已失效", "二维码过期", "二维码失效").any(text::contains) ->
                SignResult(SignStatus.QR_EXPIRED, "二维码已过期，请重新扫码", httpCode, courseName = course)
            text.contains("签到超时") ->
                SignResult(SignStatus.FAILED, "签到超时", httpCode, courseName = course)
            text.contains("未加入此课程") ->
                SignResult(SignStatus.NOT_ENROLLED, "未加入此课程", httpCode, courseName = course)
            text.contains("未知错误") ->
                SignResult(SignStatus.FAILED, "未知错误", httpCode, courseName = course)
            text.contains("签到失败") ->
                SignResult(SignStatus.FAILED, failure.find(text)?.groupValues?.get(1) ?: "签到失败", httpCode, courseName = course)
            text.contains("签到成功") ->
                SignResult(SignStatus.SUCCESS, "签到成功", httpCode, courseName = course)
            listOf("统一身份认证", "iam.tongji.edu.cn", "请输入用户名", "扫码登录").any(text::contains) ->
                SignResult(SignStatus.CREDENTIAL_EXPIRED, "登录已失效，请重新导入账号", httpCode, courseName = course)
            else ->
                SignResult(SignStatus.FAILED, "未识别的签到结果", httpCode, courseName = course)
        }
    }

    suspend fun sign(session: UserSession, url: String): SignResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        fun result(status: SignStatus, message: String, code: Int? = null, course: String? = null) =
            SignResult(status, message, code, (System.nanoTime() - started) / 1_000_000, course)
        if (!validTarget(url)) return@withContext result(SignStatus.FAILED, "签到二维码无效")
        val cookie = extractSessionCookie(session.accessToken)
            ?: return@withContext result(SignStatus.CREDENTIAL_EXPIRED, "账号缺少 Canvas 登录凭据")
        val request = Request.Builder()
            .url(url)
            .header("Cookie", "_canvas_middle_session=$cookie")
            .get()
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code in 300..399 || response.code == 401 || response.code == 403) {
                    return@withContext result(SignStatus.CREDENTIAL_EXPIRED, "登录已失效，请重新导入账号", response.code)
                }
                if (!response.isSuccessful) {
                    return@withContext result(SignStatus.FAILED, "HTTP ${response.code}", response.code)
                }
                val html = response.body?.string().orEmpty()
                val text = html
                    .replace(Regex("<[^>]+>"), " ")
                    .replace("&nbsp;", " ")
                classifyVisibleText(text, response.code).copy(
                    elapsedMs = (System.nanoTime() - started) / 1_000_000,
                    html = html
                )
            }
        } catch (e: IOException) {
            result(SignStatus.NETWORK_ERROR, "网络请求失败，请重新扫码重试")
        }
    }
}
