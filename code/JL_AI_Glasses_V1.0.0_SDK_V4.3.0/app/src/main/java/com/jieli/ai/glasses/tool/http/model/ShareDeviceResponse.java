package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ShareDeviceResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 17:42
 */
public class ShareDeviceResponse extends BaseResponse<ShareDeviceResponse.Data> {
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
