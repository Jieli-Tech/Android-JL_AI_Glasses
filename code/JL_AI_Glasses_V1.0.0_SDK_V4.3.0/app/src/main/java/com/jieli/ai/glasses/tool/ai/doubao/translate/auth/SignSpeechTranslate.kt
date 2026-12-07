package com.jieli.ai.glasses.tool.ai.doubao.translate.auth

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.BitSet
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.TreeMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * SignSpeechTranslate
 *
 * Volcano Engine API v4 HMAC-SHA256 signing
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 火山引擎语音翻译API签名
 */
class SignSpeechTranslate(
    private val region: String,
    private val service: String,
    private val host: String,
    private val path: String,
    private val ak: String,
    private val sk: String
) {

    companion object {
        private val URLENCODER = BitSet(256).apply {
            (97..122).forEach { set(it) }  // a-z
            (65..90).forEach { set(it) }   // A-Z
            (48..57).forEach { set(it) }   // 0-9
            set('-'.code); set('_'.code); set('.'.code); set('~'.code)
        }

        private const val CONST_ENCODE = "0123456789ABCDEF"
        private val UTF_8: Charset = StandardCharsets.UTF_8
        private val DATE_FORMAT = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ENGLISH)

        fun getXDate(date: Date): String {
            val timeZone = TimeZone.getTimeZone("GMT")
            if (DATE_FORMAT.timeZone != timeZone) {
                DATE_FORMAT.timeZone = timeZone
            }
            return DATE_FORMAT.format(date)
        }

        fun hashSHA256(content: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            return bytesToHex(md.digest(content))
        }

        fun hmacSHA256(key: ByteArray, content: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(content.toByteArray())
        }

        fun bytesToHex(bytes: ByteArray): String {
            return bytes.joinToString("") { String.format("%02x", it) }
        }
    }

    fun getSignUrl(apiName: String, version: String, body: ByteArray = ByteArray(0)): String {
        val xContentSha256 = hashSHA256(body)
        val xDate = getXDate(Calendar.getInstance().time)
        val shortXDate = xDate.take(8)
        val signQueries =
            "Action;Version;X-Algorithm;X-Credential;X-Date;X-NotSignBody;X-SignedHeaders;X-SignedQueries"
        val credentialScope = "$shortXDate/$region/$service/request"

        val realQueryList = TreeMap<String, String>()
        realQueryList[AIConfig.KEY_ACTION] = apiName
        realQueryList[AIConfig.KEY_VERSION] = version
        realQueryList["X-Algorithm"] = "HMAC-SHA256"
        realQueryList["X-Credential"] = "$ak/$credentialScope"
        realQueryList["X-Date"] = xDate
        realQueryList["X-NotSignBody"] = ""
        realQueryList["X-SignedHeaders"] = ""
        realQueryList["X-SignedQueries"] = signQueries

        val querySB = StringBuilder()
        for (key in realQueryList.keys) {
            querySB.append(signStringEncoder(key)).append("=")
                .append(signStringEncoder(realQueryList[key]!!)).append("&")
        }
        querySB.deleteCharAt(querySB.length - 1)

        val canonicalString = "GET\n$path\n$querySB\n\n\n\n$xContentSha256"
        val hashcanonicalString = hashSHA256(canonicalString.toByteArray())
        val signString = "HMAC-SHA256\n$xDate\n$credentialScope\n$hashcanonicalString"

        val signKey = genSigningSecretKeyV4(sk, shortXDate, region, service)
        val signature = bytesToHex(hmacSHA256(signKey, signString))

        realQueryList["X-Signature"] = signature

        val resultQuery = StringBuilder()
        for (key in realQueryList.keys) {
            resultQuery.append(signStringEncoder(key)).append("=")
                .append(signStringEncoder(realQueryList[key]!!)).append("&")
        }
        resultQuery.deleteCharAt(resultQuery.length - 1)
        return resultQuery.toString()
    }

    fun getSignHeader(
        method: String,
        queryList: Map<String, String>,
        body: ByteArray,
        date: Date,
        action: String,
        version: String
    ): Map<String, String> {
        val xContentSha256 = hashSHA256(body)
        val xDate = getXDate(date)
        val shortXDate = xDate.take(8)
        val contentType = "application/json; charset=utf-8"
        val signHeader = "host;x-date;x-content-sha256;content-type"

        val realQueryList = TreeMap(queryList)
        realQueryList[AIConfig.KEY_ACTION] = action
        realQueryList[AIConfig.KEY_VERSION] = version
        val querySB = StringBuilder()
        for (key in realQueryList.keys) {
            querySB.append(signStringEncoder(key)).append("=")
                .append(signStringEncoder(realQueryList[key]!!)).append("&")
        }
        querySB.deleteCharAt(querySB.length - 1)

        val canonicalString = method + "\n" + path + "\n" + querySB + "\n" +
                "host:" + host + "\n" +
                "x-date:" + xDate + "\n" +
                "x-content-sha256:" + xContentSha256 + "\n" +
                "content-type:" + contentType + "\n" +
                "\n" +
                signHeader + "\n" +
                xContentSha256

        val hashcanonicalString = hashSHA256(canonicalString.toByteArray())
        val credentialScope = "$shortXDate/$region/$service/request"
        val signString = "HMAC-SHA256\n$xDate\n$credentialScope\n$hashcanonicalString"

        val signKey = genSigningSecretKeyV4(sk, shortXDate, region, service)
        val signature = bytesToHex(hmacSHA256(signKey, signString))
        val sign = "HMAC-SHA256" +
                " Credential=$ak/$credentialScope" +
                ", SignedHeaders=$signHeader" +
                ", Signature=$signature"
        val url = "https://$host$path?$querySB"

        return mapOf(
            AIConfig.KEY_HOST to host,
            AIConfig.KEY_X_DATE to xDate,
            AIConfig.KEY_X_CONTENT_SHA256 to xContentSha256,
            AIConfig.KEY_CONTENT_TYPE to contentType,
            AIConfig.KEY_AUTHORIZATION to sign,
            AIConfig.KEY_URL to url
        )
    }

    private fun signStringEncoder(source: String?): String? {
        if (source == null) return null
        val buf = StringBuilder(source.length)
        val bb = UTF_8.encode(source)
        while (bb.hasRemaining()) {
            val b = bb.get().toInt() and 255
            if (URLENCODER[b]) {
                buf.append(b.toChar())
            } else if (b == 32) {
                buf.append("%20")
            } else {
                buf.append("%")
                buf.append(CONST_ENCODE[b shr 4])
                buf.append(CONST_ENCODE[b and 15])
            }
        }
        return buf.toString()
    }

    private fun genSigningSecretKeyV4(
        secretKey: String, date: String, region: String, service: String
    ): ByteArray {
        val kDate = hmacSHA256(secretKey.toByteArray(), date)
        val kRegion = hmacSHA256(kDate, region)
        val kService = hmacSHA256(kRegion, service)
        return hmacSHA256(kService, "request")
    }
}