package com.jieli.ai.glasses.tool.http.net;

import android.content.Context;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.jieli.ai.glasses.tool.http.model.LoginResponse;
import com.jieli.ai.glasses.tool.http.net.interceptor.TokenInterceptor;
import com.jieli.bluetooth.utils.JL_Log;
//import com.jieli.ai.glasses.util.JL_Log;

import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import okhttp3.Cache;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.logging.HttpLoggingInterceptor;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * @ClassName: HttpClient
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 20:30
 */
public class HttpClient {
    private static final String BASE_URL = "https://log.jieliapp.com/";
    private final Retrofit retrofit;
    private final String TAG = "HttpClient";
    private final TokenInterceptor tokenInterceptor;
    private Cache cache;

    public HttpClient(Context context) {
        tokenInterceptor = new TokenInterceptor(context);
        retrofit = createRetrofit(context, tokenInterceptor);
    }

    public void clearToken() {
        tokenInterceptor.clearToken();
    }

    public String getToken() {
        return tokenInterceptor.getToken();
    }

    public void setToken(String token) {
        tokenInterceptor.setToken(token);
    }

    public <T> T create(@NonNull Class<T> service) {
        return retrofit.create(service);
    }

    private HttpLoggingInterceptor getLogger(HttpLoggingInterceptor.Level level) {
        HttpLoggingInterceptor loggerInterceptor = new HttpLoggingInterceptor(new HttpLoggingInterceptor.Logger() {
            @Override
            public void log(@NonNull String s) {
                JL_Log.d(TAG, s);
            }
        });
        loggerInterceptor.setLevel(level);
        return loggerInterceptor;
    }

    private Retrofit createRetrofit(Context context, TokenInterceptor tokenInterceptor) {
        Gson gson = new GsonBuilder().setLenient().create();
        //缓存目录必须放**内部**存储：OkHttp 的 journal 是常开的文件句柄，放在
        ///storage/emulated/0/Android/data 下时，系统 vold 崩溃重启清理该目录会把持有句柄的进程
        //一起 SIGINT（现场表现为 App 无异常栈消失，见 2026-10-23 OTG 导入闪退分析）。
        //缓存本身对用户不可见，挪到内部存储没有功能影响。
        File cacheFile = new File(context.getCacheDir(), "http");
        long size = 50 * 1024 * 1024; //缓存文件大小 -- 50M
        cache = new Cache(cacheFile, size);
        //续期走另建的一只**裸 client**：刷新请求自己再 401 时若还经过 TokenInterceptor，
        //就会「刷新 → 401 → 再刷新」递归下去。裸 client 只留日志，不带缓存与鉴权拦截器。
        final LoginApiService refreshApi = new Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(new OkHttpClient.Builder()
                        //刷新失败会把发起请求的拦截器线程一直占着，超时必须有
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(15, TimeUnit.SECONDS)
                        .addInterceptor(getLogger(HttpLoggingInterceptor.Level.BASIC))
                        .build())
                .addConverterFactory(GsonConverterFactory.create(gson))
                .build()
                .create(LoginApiService.class);
        tokenInterceptor.setTokenRefresher(new TokenRefresher() {
            @Override
            public String refresh(String expiredToken) {
                return requestNewToken(refreshApi, expiredToken);
            }
        });
        return new Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(new OkHttpClient.Builder()
                        .cache(cache)
                        .addInterceptor(tokenInterceptor)//token
                        .addInterceptor(getLogger(HttpLoggingInterceptor.Level.BODY))//http打印
                        .build())
                .addConverterFactory(GsonConverterFactory.create(gson))
                .build();
    }

    /**
     * 同步换一张新 token（供 TokenInterceptor 在 401 时调用）
     *
     * **只有真的从响应里解析出 accessToken 才算成功**：只看 HTTP 200 + code==0 的话，服务端
     * 返回「成功但不带 token」时会把旧 token 当成新的继续用，下一次请求照样 401，用户就在
     * 「刚续期完又被踢下线」之间反复。
     *
     * @param expiredToken 已经失效的 token，服务端要靠它认人
     * @return 新的 accessToken；失败返回 null
     */
    private String requestNewToken(LoginApiService refreshApi, String expiredToken) {
        try {
            Response<LoginResponse> response = refreshApi.refreshTokenWithToken(expiredToken).execute();
            if (!response.isSuccessful() || response.body() == null) {
                JL_Log.w(TAG, "requestNewToken", "http failed, code: " + response.code());
                return null;
            }
            LoginResponse body = response.body();
            if (body.getCode() != 200 && body.getCode() != 0) {
                JL_Log.w(
                        TAG, "requestNewToken",
                        "business failed, code: " + body.getCode() + ", msg: " + body.getMsg()
                );
                return null;
            }
            LoginResponse.Data data = body.getT();
            String newToken = data == null ? null : data.getAccessToken();
            if (newToken == null || newToken.isEmpty()) {
                JL_Log.w(TAG, "requestNewToken", "no accessToken in response.");
                return null;
            }
            return newToken;
        } catch (Exception e) {
            JL_Log.w(TAG, "requestNewToken", "failed: " + e);
            return null;
        }
    }

    /**
     * 删除对应请求缓存缓存
     *
     * @param request 请求
     */
    public void removeCache(Request request) {
        String url = request.url().toString();
        try {
            Iterator<String> iterable = cache.urls();
            while (iterable.hasNext()) {
                String curr = iterable.next();
                if (curr.equals(url)) {
                    iterable.remove();
                    break;
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void cleanCache() {
        try {
            Iterator<String> iterable = cache.urls();
            while (iterable.hasNext()) {
                iterable.next();
                iterable.remove();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
    
}