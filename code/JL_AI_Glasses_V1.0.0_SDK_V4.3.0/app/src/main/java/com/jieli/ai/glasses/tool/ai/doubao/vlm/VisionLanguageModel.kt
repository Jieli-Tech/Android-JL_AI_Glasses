package com.jieli.ai.glasses.tool.ai.doubao.vlm

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 *
 * @ClassName:      VisionLanguageModel
 * @Description:     多模态大模型
 * @Author:         ZhangHuanMing
 * @CreateDate:     2026/8/24 10:15
 */
class VisionLanguageModel {


    fun init() {
        val client = OkHttpClient()
        val body =
            """{"model":"<endpoint_id>","messages":[{"role":"user","content":"你好"}]}""".trimIndent()
        val req = Request.Builder()
            .url("https://ark.cn-beijing.volces.com/api/v3/chat/completions")
            .addHeader("Authorization", "Bearer <ARK_API_KEY>")
            .addHeader("Content-Type", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).enqueue(object : Callback {
            override fun onResponse(call: Call, r: Response) {
                println(r.body?.string())
            }

            override fun onFailure(call: Call, e: IOException) {
                e.printStackTrace()
            }
        })
    }
}