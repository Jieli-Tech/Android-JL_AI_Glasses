package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: LoginResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:41
 */
public class LoginResponse extends BaseResponse<LoginResponse.Data> {
    public static class Data {
        private String accessToken;

        public String getAccessToken() {
            return accessToken;
        }

        public void setAccessToken(String accessToken) {
            this.accessToken = accessToken;
        }
    }
}
