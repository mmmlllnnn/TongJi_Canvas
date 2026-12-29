package com.mln.tongji_canvas.data

import android.content.Context
import com.mln.tongji_canvas.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class Contributor(val login: String, val avatarUrl: String)

internal object ContributorRepository {
    private const val DEVELOPER_ID = 76090228L
    private val client by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }

    fun contributors(context: Context): Flow<List<Contributor>> = flow {
        val prefs = context.getSharedPreferences("contributors", Context.MODE_PRIVATE)
        val cached = prefs.getString("data", null)?.let(::parse)
        if (cached != null) {
            emit(cached)
            val age = System.currentTimeMillis() - prefs.getLong("updated_at", 0L)
            if (age in 0L until TimeUnit.DAYS.toMillis(7)) return@flow
        }

        val request = Request.Builder()
            .url(context.getString(R.string.about_contributors_url))
            .header("User-Agent", "TongJi-Canvas-Android")
            .build()
        val json = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@flow
                response.body?.string() ?: return@flow
            }
        } catch (_: IOException) {
            return@flow
        }
        val updated = parse(json) ?: return@flow
        prefs.edit()
            .putString("data", json)
            .putLong("updated_at", System.currentTimeMillis())
            .apply()
        emit(updated)
    }.flowOn(Dispatchers.IO)

    private fun parse(json: String): List<Contributor>? = try {
        val users = JSONArray(json)
        buildList {
            for (i in 0 until users.length()) {
                val user = users.getJSONObject(i)
                if (user.getString("type") != "User" || user.getLong("id") == DEVELOPER_ID) continue
                add(Contributor(user.getString("login"), user.getString("avatar_url")))
            }
        }
    } catch (_: JSONException) {
        null
    }
}
