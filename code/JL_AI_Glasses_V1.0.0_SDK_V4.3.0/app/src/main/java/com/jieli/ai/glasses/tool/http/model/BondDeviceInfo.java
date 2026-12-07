package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: BondDeviceInfo
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/17 15:31
 */
public class BondDeviceInfo {
    // id
    private int id;
    //是否是主用户
    private boolean master;
    //设备唯一标识（ 蓝牙mac地址）
    private String uuid;
    //设备名称
    private String name;
    //设备信息
    private String info;
    //创建时间
    private String createTime;
    //绑定关系id
    private int relateId;

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public boolean isMaster() {
        return master;
    }

    public void setMaster(boolean master) {
        this.master = master;
    }

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getInfo() {
        return info;
    }

    public void setInfo(String info) {
        this.info = info;
    }

    public String getCreateTime() {
        return createTime;
    }

    public void setCreateTime(String createTime) {
        this.createTime = createTime;
    }

    public int getRelateId() {
        return relateId;
    }

    public void setRelateId(int relateId) {
        this.relateId = relateId;
    }

    @Override
    public String toString() {
        return "BondDeviceInfo{" +
                "id=" + id +
                ", master=" + master +
                ", uuid='" + uuid + '\'' +
                ", name='" + name + '\'' +
                ", info='" + info + '\'' +
                ", createTime=" + createTime +
                ", relateId=" + relateId +
                '}';
    }
}
