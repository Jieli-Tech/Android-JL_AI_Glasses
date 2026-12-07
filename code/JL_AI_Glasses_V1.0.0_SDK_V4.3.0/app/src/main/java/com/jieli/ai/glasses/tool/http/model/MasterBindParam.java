package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: MasterBindParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/17 9:02
 */
public class MasterBindParam {
    private String deviceUuid;
    private String deviceName;
    private String info;

    public String getDeviceUuid() {
        return deviceUuid;
    }

    public void setDeviceUuid(String deviceUuid) {
        this.deviceUuid = deviceUuid;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public void setDeviceName(String deviceName) {
        this.deviceName = deviceName;
    }

    public String getInfo() {
        return info;
    }

    public void setInfo(String info) {
        this.info = info;
    }
}
