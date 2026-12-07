package com.jieli.ai.glasses.tool.http.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * @ClassName: DeviceInfo
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/17 14:26
 */
public class LocalCacheDeviceInfo {
    // 设备 ID
    private int id;
    // 设备名称
    private String name;
    // 设备 MAC 地址
    private String macAddress;
    // 设备许可证
    private String license;
    // 是否是主用户
    private boolean isMaster;

    // 无参构造函数
    public LocalCacheDeviceInfo() {
    }

    // 全参构造函数
    public LocalCacheDeviceInfo(int id, String name, String macAddress, String license, boolean isMaster) {
        this.id = id;
        this.name = name;
        this.macAddress = macAddress;
        this.license = license;
        this.isMaster = isMaster;
    }

    // Getter 和 Setter 方法
    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name == null) {
            throw new IllegalArgumentException("Name cannot be null");
        }
        this.name = name;
    }

    public String getMacAddress() {
        return macAddress;
    }

    public void setMacAddress(String macAddress) {
        if (macAddress == null) {
            throw new IllegalArgumentException("MAC address cannot be null");
        }
        this.macAddress = macAddress;
    }

    public String getLicense() {
        return license;
    }

    public void setLicense(String license) {
        if (license == null) {
            throw new IllegalArgumentException("License cannot be null");
        }
        this.license = license;
    }

    public boolean isMaster() {
        return isMaster;
    }

    public void setMaster(boolean master) {
        isMaster = master;
    }

    // 重写 toString 方法
    @Override
    public String toString() {
        return "LocalCacheDeviceInfo{" +
                "id=" + id +
                ", name='" + name + '\'' +
                ", macAddress='" + macAddress + '\'' +
                ", license='" + license + '\'' +
                ", isMaster=" + isMaster +
                '}';
    }

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("name", name);
        json.put("macAddress", macAddress);
        json.put("license", license);
        json.put("isMaster", isMaster);
        return json;
    }

}