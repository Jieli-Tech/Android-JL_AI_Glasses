package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: KeyResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/27 9:40
 */
public class KeyResponse extends BaseResponse<KeyResponse.Data> {
    public static class Data {
        private String key;

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }
    }
}
