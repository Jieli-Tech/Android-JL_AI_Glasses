package com.jieli.ai.glasses.tool.http.net.interceptor;

import static android.content.Context.MODE_PRIVATE;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jieli.ai.glasses.tool.http.net.ErrorCode;
import com.jieli.ai.glasses.tool.http.net.TokenRefresher;
import com.jieli.bluetooth.utils.JL_Log;

import java.io.IOException;
import java.lang.ref.WeakReference;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * @ClassName: TokenInterceptor
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/4/8 14:49
 */
public class TokenInterceptor implements Interceptor {

    private static final String TAG = "TokenInterceptor";

    /**
     * token 失效时抛出的异常信息。
     *
     * NetworkEBikeHttpManager.handleFailure 依赖该字符串判定是否跳转登录页，
     * 修改此处需同步修改调用方。
     */
    private static final String MSG_TOKEN_EXPIRED = "Token expired";

    /**
     * 账号已不存在时服务端返回的业务错误信息，见 {@link #isAccountNotExists}。
     */
    private static final String MSG_SOURCE_NULL = "Source must not be null";

    private String token;
    private WeakReference<Context> contextWeakReference;
    private final String KEY_SP_NAME = "HTTP_MODULE";
    private final String KEY_TOKEN = "jwt";

    /**
     * 续期器；为空时退化成「401 直接登出」的老行为
     */
    private TokenRefresher tokenRefresher;

    /**
     * 续期去重锁
     *
     * 多个请求可能同时撞上 401，没有它就会并发打出好几发 refreshToken。持锁的那一个真去刷，
     * 其余的在锁上等——等到了先看 token 是不是已经被换掉，是就直接复用，不再打接口。
     *
     * 持锁期间会阻塞在网络请求上：这是刻意的，OkHttp 的拦截器跑在各自的连接线程上，
     * 阻塞它们不影响主线程。
     */
    private final Object refreshLock = new Object();

    public TokenInterceptor(Context context) {
        contextWeakReference = new WeakReference<>(context);
        token = context.getSharedPreferences(KEY_SP_NAME, MODE_PRIVATE).getString(KEY_TOKEN, "");
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
        Context context = contextWeakReference.get();
        if (context == null) return;
        SharedPreferences sharedPreferences = context.getSharedPreferences(KEY_SP_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString(KEY_TOKEN, token);
        editor.apply();
    }

    public void clearToken() {
        token = "";
        Context context = contextWeakReference.get();
        if (context == null) return;
        SharedPreferences sharedPreferences = context.getSharedPreferences(KEY_SP_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.remove(KEY_TOKEN);
        editor.apply();
    }

    /**
     * 注入续期器（由 HttpClient 在构造时调用）
     */
    public void setTokenRefresher(TokenRefresher tokenRefresher) {
        this.tokenRefresher = tokenRefresher;
    }

    /**
     * 判断响应是否为「账号已不存在」。
     *
     * 账号被删除后（可能是在其它设备或网页端删除的），本地仍残留旧 token，
     * 此时请求用户信息，服务端返回 HTTP 200 + {"code":500,"msg":"Source must not be null"}。
     * 这是服务端的实现细节，并非标准的 401，需要单独识别并按 token 失效处理。
     *
     * 注意：不能把 500 一律当作 token 失效 —— 那会让服务端偶发错误也把用户踢下线，
     * 因此这里额外匹配了 msg。
     *
     * FIXME: 建议服务端在账号不存在时返回 401，届时可移除该判断。
     */
    private boolean isAccountNotExists(@NonNull JsonObject jsonObject, int code) {
        if (code != ErrorCode.INTERNAL_SERVER_ERROR) return false;
        JsonElement msgElement = jsonObject.get("msg");
        if (msgElement == null || !msgElement.isJsonPrimitive()) return false;
        return MSG_SOURCE_NULL.equals(msgElement.getAsString());
    }

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Request request = chain.request();
        String path = request.url().encodedPath();
        boolean isLogin = path.endsWith("wxAuthLogin");
        boolean responseHasToken = isLogin || path.endsWith("refreshToken")
                || path.endsWith("registerByMobile")
                || path.endsWith("loginByPassword")
                || path.endsWith("registerByWxAuthKey")
                || path.endsWith("loginByMobile");
        String usedToken = token == null ? "" : token;
        if (!isLogin) {
            request = request.newBuilder()
                    .addHeader(KEY_TOKEN, usedToken)
                    .build();
        }
        Response response = chain.proceed(request);
        //成功响应要读一次 body 才能判业务码，读完必须重建，否则下游拿不到内容
        String body = peekBodyText(response);
        if (isTokenInvalid(response.code(), body)) {
            // accessToken 过期：先续期再重放一次。**不能直接登出** —— 老实现到这里就
            // clearToken + 抛 Token expired，调用方随即清掉本地用户信息并把用户踢回登录页，
            // 而 accessToken 本来就有有效期，这是必然会发生的正常情况。
            String freshToken = refreshToken(usedToken);
            if (freshToken == null) {
                // 续期也失败（refreshToken 本身失效、断网、账号被删）：按登出处理
                clearToken();
                throw new IOException(MSG_TOKEN_EXPIRED);
            }
            JL_Log.i(TAG, "intercept", "token refreshed, retry request: " + path);
            Request retryRequest = request.newBuilder()
                    .header(KEY_TOKEN, freshToken)
                    .build();
            response = chain.proceed(retryRequest);
            body = peekBodyText(response);
            if (isTokenInvalid(response.code(), body)) {
                //换了新 token 依然失效：不再重试，按登出处理
                clearToken();
                throw new IOException(MSG_TOKEN_EXPIRED);
            }
        }
        if (responseHasToken) {
            saveTokenFromResponse(body, path);
        }
        return rebuildResponse(response, body);
    }

    /**
     * 把成功响应的 body 读出来（会消耗原 body）
     *
     * @return 响应体文本；失败响应或没有 body 时返回 null（调用方据此原样返回响应）
     */
    private String peekBodyText(@NonNull Response response) {
        if (!response.isSuccessful()) return null;
        ResponseBody responseBody = response.body();
        if (responseBody == null) return null;
        try {
            return responseBody.string();
        } catch (IOException e) {
            JL_Log.w(TAG, "peekBodyText", "read body failed: " + e);
            return null;
        }
    }

    /**
     * 用读出来的文本重建响应（[peekBodyText] 已经把它消耗掉了）
     */
    @NonNull
    private Response rebuildResponse(@NonNull Response response, String body) {
        if (body == null) return response;
        ResponseBody responseBody = response.body();
        if (responseBody == null) return response;
        return response.newBuilder()
                .body(ResponseBody.create(responseBody.contentType(), body))
                .build();
    }

    /**
     * 判断这次响应是否意味着 accessToken 已失效
     *
     * 三种口径：HTTP 401、业务码 401、以及「账号已不存在」那个伪装的 500。
     *
     * @param body 成功响应的 body 文本（[peekBodyText] 的结果），失败响应传 null
     */
    private boolean isTokenInvalid(int httpCode, String body) {
        if (httpCode == ErrorCode.UNAUTHORIZED) return true;
        if (body == null) return false;
        try {
            JsonObject jsonObject = JsonParser.parseString(body).getAsJsonObject();
            if (!jsonObject.has("code")) return false;
            int code = jsonObject.get("code").getAsInt();
            return code == ErrorCode.UNAUTHORIZED || isAccountNotExists(jsonObject, code);
        } catch (Exception e) {
            //不是 JSON（或结构对不上）：按「与 token 无关」处理，别把正常响应当成失效
            return false;
        }
    }

    /**
     * 同步续期，并返回可用于重放的新 token
     *
     * @param usedToken 本次请求发出去时用的 token
     * @return 新 token；续期失败返回 null
     */
    private String refreshToken(String usedToken) {
        TokenRefresher refresher = tokenRefresher;
        if (refresher == null) {
            JL_Log.w(TAG, "refreshToken", "no token refresher, skip.");
            return null;
        }
        synchronized (refreshLock) {
            //别的线程已经刷过了：直接复用，别重复打接口
            if (token != null && !token.isEmpty() && !token.equals(usedToken)) {
                JL_Log.i(TAG, "refreshToken", "token already refreshed by another request, reuse it.");
                return token;
            }
            String freshToken = refresher.refresh(usedToken);
            if (freshToken == null || freshToken.isEmpty()) {
                JL_Log.w(TAG, "refreshToken", "refresh failed, token stays invalid.");
                return null;
            }
            setToken(freshToken);
            JL_Log.i(TAG, "refreshToken", "refresh success.");
            return freshToken;
        }
    }

    /**
     * 从登录 / 注册 / 续期的响应里取 accessToken 落盘
     *
     * **取不到 token 必须留痕**：这条路径的调用方（NetworkEBikeHttpManager）会按 HTTP 200 +
     * code==0 判定「已登录」，若服务端回了成功却没带 token，就会出现「本地标记是已登录、
     * 实际每个请求都 401」的状态，只能靠这条日志定位。
     */
    private void saveTokenFromResponse(String body, String path) {
        if (body == null) return;
        try {
            JsonObject jsonObject = JsonParser.parseString(body).getAsJsonObject();
            JsonElement dataElement = jsonObject.get("data");
            if (dataElement == null || !dataElement.isJsonObject()) {
                JL_Log.w(TAG, "saveTokenFromResponse", "no data in response, path: " + path);
                return;
            }
            JsonObject dataObject = dataElement.getAsJsonObject();
            if (!dataObject.has("accessToken")) {
                JL_Log.w(TAG, "saveTokenFromResponse", "no accessToken in response, path: " + path);
                return;
            }
            String newToken = dataObject.get("accessToken").getAsString();
            if (newToken.isEmpty()) {
                JL_Log.w(TAG, "saveTokenFromResponse", "empty accessToken, path: " + path);
                return;
            }
            token = newToken;
            Context context = contextWeakReference.get();
            if (context != null) {
                SharedPreferences sharedPreferences = context.getSharedPreferences(KEY_SP_NAME, MODE_PRIVATE);
                SharedPreferences.Editor editor = sharedPreferences.edit();
                editor.putString(KEY_TOKEN, token);
                editor.apply();
            }
            JL_Log.i(TAG, "saveTokenFromResponse", "token saved, path: " + path);
        } catch (Exception e) {
            JL_Log.w(TAG, "saveTokenFromResponse", "parse response failed: " + e);
        }
    }
}
