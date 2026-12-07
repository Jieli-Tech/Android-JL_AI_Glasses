package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ShareDeviceParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 17:41
 */
public class ShareDeviceParam {
    private int deviceId;
    private int expire;

    public int getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(int deviceId) {
        this.deviceId = deviceId;
    }

    public int getExpire() {
        return expire;
    }

    public void setExpire(int expire) {
        this.expire = expire;
    }
}
