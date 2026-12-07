package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: WeChatLoginParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 11:26
 */
public class WeChatLoginResponse extends BaseResponse<WeChatLoginResponse.Data> {
    public static class Data {
        private String accessToken;
        private String key;//如果用户是未注册的，该值不为空，注册时同时提交该key值

        public String getAccessToken() {
            return accessToken;
        }

        public void setAccessToken(String accessToken) {
            this.accessToken = accessToken;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }
        public boolean isRegistered() {
            return key == null;
        }
    }
}
