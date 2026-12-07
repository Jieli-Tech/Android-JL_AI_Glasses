package com.jieli.ai.glasses.tool.http;// package name;

import java.net.URL;
import java.net.HttpURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @describe Update Checker
 * @date 2023-06-06
 */
public final class UpdateChecker {
    public static final List<String> PGYER_API_HOSTS = Arrays.asList(
            "https://api.pgyer.com/",
            "https://www.xcxwo.com/",
            "https://www.pgyerapp.com/"
            // "https://www.appsfore.com/"
            );
    public static final String APP_CHECK_PATH = "apiv2/app/check";
    public String _api_key = "";

    /**
     * @param _api_key 蒲公英 api key
     */
    public UpdateChecker(String _api_key) {
        this._api_key = _api_key;
    }

    /**
     * 检测App是否有更新
     * @see <a href="https://www.pgyer.com/doc/view/api#appUpdate">https://www.pgyer.com/doc/view/api#appUpdate</a>
     *
     * @param appKey appKey
     * @param buildVersion (选填)使用 App 本身的 Build 版本号，Android 对应字段为 versionname, iOS 对应字段为 version
     * @param buildBuildVersion (选填)使用蒲公英生成的自增 Build 版本号
     * @param channelKey (选填)渠道KEY
     * @param callback 结果回调
     */
    public void check(String appKey, String buildVersion, Integer buildBuildVersion, String channelKey, Callback callback) {
        request(0, appKey, buildVersion, buildBuildVersion, channelKey, callback);
    }

    /**
     * 向第 hostIndex 个域名发起一次检测，失败时由回调决定要不要换下一个
     *
     * 域名游标是**方法参数**而不是字段/静态变量：MainActivity 与「关于」页各持一个 UpdateChecker，
     * 两条检测可能同时在跑，共享游标会互相改写（现场日志里出现过「最终报错来自主域名 api.pgyer.com，
     * 但串行重试的最终报错只可能来自最后一个域名」的自相矛盾）。游标跟着这次检测走，既不受并发影响，
     * 每次 check() 也天然从主域名重新开始 —— 之前它只增不减，一次失败推到末尾后整个进程生命周期内
     * 都回不到主域名。
     */
    private void request(int hostIndex, String appKey, String buildVersion, Integer buildBuildVersion, String channelKey, Callback callback) {
        Map<String, String> data = new HashMap<>();

        data.put("_api_key", _api_key);
        data.put("appKey", appKey);
        data.put("buildVersion", buildVersion == null ? "" : buildVersion);
        data.put("buildBuildVersion", buildBuildVersion == null ? "" : (buildBuildVersion + ""));
        data.put("channelKey", channelKey == null ? "" : channelKey);

        String apiEndpoint = PGYER_API_HOSTS.get(hostIndex).concat(APP_CHECK_PATH);
        Http.post(apiEndpoint, data, new Http.Callback() {
            @Override
            public Boolean response(String response) {
                Map<String, String> dataMap = parseResponse(response);
                if (dataMap == null) {
                    callback.error("response no data", false);
                    return false;
                }

                if (dataMap.containsKey("message")) {
                    // 服务端已经把话说清楚了（API Key 无效之类），换域名再问一遍不会得到别的答案
                    callback.error(dataMap.get("message"), false);
                    return false;
                }

                UpdateInfo updateInfo = new UpdateInfo();
                updateInfo.buildBuildVersion = parseInt(dataMap.get("buildBuildVersion"));
                updateInfo.forceUpdateVersion = text(dataMap.get("forceUpdateVersion"));
                updateInfo.forceUpdateVersionNo = text(dataMap.get("forceUpdateVersionNo"));
                updateInfo.needForceUpdate = "true".equals(dataMap.get("needForceUpdate"));
                updateInfo.downloadURL = text(dataMap.get("downloadURL"));
                updateInfo.buildHaveNewVersion = "true".equals(dataMap.get("buildHaveNewVersion"));
                updateInfo.buildVersionNo = text(dataMap.get("buildVersionNo"));
                updateInfo.buildVersion = text(dataMap.get("buildVersion"));
                updateInfo.buildShortcutUrl = text(dataMap.get("buildShortcutUrl"));
                // 安装落地页（下载页）。文档里这个字段拼写是 appURl（大写 R），但接口实际大小写不一定
                // 跟文档一致，两种都认
                updateInfo.appUrl = text(dataMap.get("appURl"));
                if (updateInfo.appUrl.isEmpty()) {
                    updateInfo.appUrl = text(dataMap.get("appUrl"));
                }
                updateInfo.buildUpdateDescription = text(dataMap.get("buildUpdateDescription"));
                callback.result(updateInfo);
                return true;
            }

            @Override
            public void error(String message, boolean networkError) {
                // 只有传输层没走通才换备用域名重试
                if (networkError && hostIndex < PGYER_API_HOSTS.size() - 1) {
                    request(hostIndex + 1, appKey, buildVersion, buildBuildVersion, channelKey, callback);
                    return;
                }
                callback.error(message, networkError);
            }
        });
    }

    /**
     * 取整型字段：字段缺失或值不是数字都按 0 处理
     *
     * 这里是 Http 线程里的回调，抛出去就是未捕获异常——会被 SDK 的 CrashHandler 静默杀掉进程，
     * 而版本检测只是锦上添花，不该因此让 App 闪退。
     */
    private static int parseInt(String value) {
        if (value == null) return 0;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 取字符串字段：字段缺失按空串处理（原来的 dataMap.get(...).equals(...) 缺字段会 NPE）
     */
    private static String text(String value) {
        return value == null ? "" : value;
    }

    private Map<String, String> parseResponse(String response) {
        Map<String, String> responseMap = new HashMap<>();
        String responseRegexp = "^\\{\"code\":(.*),\"message\":\"(.*?)\".*\\}$";
        Pattern responsePattern = Pattern.compile(responseRegexp);
        Matcher responseMatcher = responsePattern.matcher(response);

        if (responseMatcher.find()) {
            responseMap.put("code", responseMatcher.group(1));
            responseMap.put("message", responseMatcher.group(2));
        } else {
            return null;
        }

        String data = "";
        String responseDataRegexp = "^\\{\"code\":.*,\"message\":\".*\",\"data\":(.*)\\}$";
        Pattern responseDataPattern = Pattern.compile(responseDataRegexp);
        Matcher responseDataMatcher = responseDataPattern.matcher(response);

        if (responseDataMatcher.find()) {
            data = responseDataMatcher.group(1);
        } else {
            return responseMap;
        }

        Map<String, String> dataMap = new HashMap<>();
        // value 不能写成 ".*?"：响应里带 \x 转义序列(如地址的 \/)，非贪婪匹配碰上转义引号会提前收尾，
        // 把后面的字段整体切错位。这里显式允许 \x。
        String dataRegexp = "\"(.*?)\":(\"(?:[^\"\\\\]|\\\\.)*\"|true|false)";
        Pattern dataPattern = Pattern.compile(dataRegexp);
        Matcher dataMatcher = dataPattern.matcher(data);

        while (dataMatcher.find()) {
            String key = dataMatcher.group(1);
            String value = dataMatcher.group(2);
            if (value.equals("true") || value.equals("false")) {
                dataMap.put(key, value);
            } else {
                dataMap.put(key, unescapeJson(value.substring(1, value.length() - 1)));
            }
        }

        return dataMap;
    }

    /**
     * 还原 JSON 字符串里的转义序列
     *
     * 蒲公英的响应把 `/` 转义成了 `\/`（JSON 允许但非必需）。这里以前只还原 unicode 转义（反斜杠加 u
     * 加四位十六进制），`\/` 被原样带进
     * 下载地址，App 拿到的是 `https:\/\/www.pgyer.com\/xxxx` —— `Uri.parse` 仍能认出 `https` 这个 scheme
     * （所以浏览器确实被拉起来了，看着像"跳转成功"），但地址里的反斜杠让浏览器不认这是个网址：
     * Chrome/夸克这类会容错当成路径，HeyTap(realme/OPPO 自带) 这类直接当搜索词，用户看到的就是
     * 「点去下载页，结果跳浏览器做了一次百度搜索」。
     *
     * 必须**逐个字段**还原，不能对整串响应做：`"` 还原成 `"` 会破坏引号配对，让上面的正则切错字段。
     */
    private static String unescapeJson(String text) {
        if (text == null || text.indexOf('\\') < 0) return text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 >= text.length()) {
                sb.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (i + 4 < text.length()) {
                        try {
                            sb.append((char) Integer.parseInt(text.substring(i + 1, i + 5), 16));
                            i += 4;
                            break;
                        } catch (NumberFormatException ignored) {
                            // 不是合法的 unicode 转义，按字面量原样保留
                        }
                    }
                    sb.append(next);
                    break;
                default: sb.append(next);
            }
        }
        return sb.toString();
    }

    public class UpdateInfo {
        /** 蒲公英生成的用于区分历史版本的build号 */
        public Integer buildBuildVersion = 0;
        /** 强制更新版本号（未设置强置更新默认为空） */
        public String forceUpdateVersion = "";
        /** 强制更新的版本编号 */
        public String forceUpdateVersionNo = "";
        /** 是否强制更新 */
        public Boolean needForceUpdate = false;
        /** 应用安装地址（直装链接，请求即开始下载 APK；**带 API Key**，文档标为敏感链接） */
        public String downloadURL = "";
        /**
         * 应用安装落地页地址（下载页，如 `https://www.pgyer.com/abcd`）
         *
         * 与 [downloadURL] 的区别：这是给人看的网页 —— 先展示应用信息、用户再点安装，**不含 API Key**。
         * 丢给浏览器要用这个，别把带鉴权参数的直装链接暴露在地址栏/历史记录里。
         */
        public String appUrl = "";
        /** 是否有新版本 */
        public Boolean buildHaveNewVersion = false;
        /** 上传包的版本编号，默认为1 (即编译的版本号，一般来说，编译一次会变动一次这个版本号, 在 Android 上叫 Version Code。对于 iOS 来说，是字符串类型；对于 Android 来说是一个整数。例如：1001，28等。) */
        public String buildVersionNo = "";
        /** 版本号, 默认为1.0 (是应用向用户宣传时候用到的标识，例如：1.1、8.2.1等。) */
        public String buildVersion = "";
        /** 应用短链接 */
        public String buildShortcutUrl = "";
        /** 应用更新说明 */
        public String buildUpdateDescription = "";
    }

    public interface Callback {
        public void result(UpdateInfo updateInfo);

        /**
         * @param message 失败原因（传输层异常原文 / 服务端返回的 message）
         * @param networkError true = 传输层没走通（DNS 解析失败、连接/读写超时、TLS 失败），
         *                     false = 走到了服务端但结果不对（HTTP 非 200、响应解析不出、服务端报错）
         */
        public void error(String message, boolean networkError);
    }

    private static class Http {
        private static final Integer TIMEOUT = 3000;
        private static final String BOUNDARY = UUID.randomUUID().toString();

        public static void get(String url, Map<String, String> query, Callback callback) {
            request(url, "GET", query, null, callback);
        }

        public static void post(String url, Map<String, String> data, Callback callback) {
            request(url, "POST", null, data, callback);
        }

        public static void request(String url, String method, Map<String, String> query, Map<String, String> data, Callback callback) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String queryString = "";
                        if (method.equals("GET") && query != null) {
                            queryString = makeQueryString(query);
                        }

                        HttpURLConnection connection = (HttpURLConnection) new URL(url + "?" + queryString).openConnection();
                        connection.setRequestMethod(method);
                        connection.setUseCaches(false);
                        connection.setConnectTimeout(TIMEOUT);
                        connection.setReadTimeout(TIMEOUT);

                        if (method.equals("POST") && data != null) {
                            connection.setDoInput(true);
                            connection.setDoOutput(true);
                            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + BOUNDARY);
                            connection.setRequestProperty("Accept", "application/json");

                            OutputStream outputStream = connection.getOutputStream();
                            outputStream.write(makeFormData(data).getBytes());
                            outputStream.close();
                        }

                        connection.connect();
                        int responseCode = connection.getResponseCode();
                        if (responseCode == 200) {
                            String response = readResponse(connection);
                            callback.response(response);
                        } else {
                            // 能拿到状态码就说明网是通的，不算网络问题
                            callback.error("Status Code " + responseCode, false);
                        }
                        connection.disconnect();
                    } catch (Exception e) {
                        callback.error(e.getMessage(), isNetworkError(e));
                    }
                }
            }).start();
        }

        /**
         * 判据只认异常类型，不认 message 文案 —— 文案是 OkHttp/各 ROM 自己拼的
         * （如 `failed to connect to api.pgyer.com/113.96.129.54 (port 443) after 3000ms`），抓不住。
         * DNS 解析失败、连接/读写超时、TLS 失败抛的都是 IOException 子类，走这条就够。
         */
        private static boolean isNetworkError(Exception e) {
            return e instanceof IOException;
        }

        private static String makeQueryString(Map<String, String> query) {
            //不能用 String.join：它是 API 26 才有的方法，minSdk 是 24（Android 7.0/7.1 上会 NoSuchMethodError）
            StringBuilder builder = new StringBuilder();
            for (String key : query.keySet()) {
                if (builder.length() > 0) {
                    builder.append("&");
                }
                builder.append(key).append("=").append(query.get(key));
            }
            return builder.toString();
        }

        private static String makeFormData(Map<String, String> data) {
            StringBuilder formData = new StringBuilder();;
            for (String key: data.keySet()) {
                formData.append(String.format("--%s\r\n", BOUNDARY));
                formData.append(String.format("Content-Disposition: form-data; name=\"%s\"\r\n", key));
                formData.append("\r\n");
                formData.append(String.format("%s\r\n", data.get(key)));
            }
            formData.append(String.format("--%s--\r\n", BOUNDARY));
            return formData.toString();
        }

        private static String readResponse(HttpURLConnection connection) {
            try {
                InputStream inputStream = connection.getInputStream();
                ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
                byte[] buffer = new byte[256];
                int readLength = 0;

                while ((readLength = inputStream.read(buffer)) > 0) {
                    outputStream.write(buffer, 0, readLength);
                }

                String response = new String(outputStream.toByteArray(), StandardCharsets.UTF_8);
                inputStream.close();
                outputStream.close();
                return response;
            } catch (Exception e) {
                e.printStackTrace();
            }
            return "";
        }

        public interface Callback {
            public Boolean response(String response);
            public void error(String message, boolean networkError);
        }
    }
}