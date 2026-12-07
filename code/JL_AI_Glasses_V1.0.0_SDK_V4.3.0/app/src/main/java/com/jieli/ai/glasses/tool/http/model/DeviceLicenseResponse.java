package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: DeviceLicenseResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/17 9:15
 */
public class DeviceLicenseResponse extends BaseResponse<DeviceLicenseResponse.Data> {

    public static class Data {
        private int deviceId;
        private String license;

        public int getDeviceId() {
            return deviceId;
        }

        public void setDeviceId(int deviceId) {
            this.deviceId = deviceId;
        }

        public String getLicense() {
            return license;
        }

        public void setLicense(String license) {
            this.license = license;
        }
    }
}
