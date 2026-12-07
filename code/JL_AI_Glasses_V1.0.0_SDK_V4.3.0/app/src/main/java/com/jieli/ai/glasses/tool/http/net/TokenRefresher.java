package com.jieli.ai.glasses.tool.http.net;

/**
 * accessToken 续期器
 *
 * @ClassName: TokenRefresher
 * @Description: 由 [HttpClient] 实现并注入 [com.jieli.ai.glasses.tool.http.net.interceptor.TokenInterceptor]
 *
 * 拦截器在收到 401 时要能**同步**换一张新 token 再重放原请求，而这次续期本身不能再走同一个
 * 拦截器（会递归：刷新请求 401 → 又去刷新）。所以续期走的是另建的一只「裸」OkHttpClient，
 * 由这里以接口形式交给拦截器，避免两者互相依赖。
 */
public interface TokenRefresher {

    /**
     * 同步刷新 token
     *
     * **调用方会阻塞在网络请求上**，实现方自己保证超时。
     *
     * @param expiredToken 已经失效的 token（服务端要靠它认人，放在 jwt 头里）
     * @return 新的 accessToken；刷新失败返回 null
     */
    String refresh(String expiredToken);
}
