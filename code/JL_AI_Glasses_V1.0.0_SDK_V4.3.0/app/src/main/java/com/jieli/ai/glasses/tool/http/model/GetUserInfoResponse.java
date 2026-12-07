package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: GetUserInfoResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 17:38
 */
public class GetUserInfoResponse {
    //用户id
    private int userId;
    //用户名
    private String userName;
    //头像
    private String avatar;
    //性别
    private int sex;
    //关系id
    private int relateId;
    //蓝牙地址
    private String macAddress;

    @Override
    public String toString() {
        return "SubUserResponse{" +
                "userId=" + userId +
                ", userName='" + userName + '\'' +
                ", avatar='" + avatar + '\'' +
                ", sex=" + sex +
                ", relateId=" + relateId +
                ", macAddress='" + macAddress + '\'' +
                '}';
    }

    public int getUserId() {
        return userId;
    }

    public void setUserId(int userId) {
        this.userId = userId;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public int getSex() {
        return sex;
    }

    public void setSex(int sex) {
        this.sex = sex;
    }

    public int getRelateId() {
        return relateId;
    }

    public void setRelateId(int relateId) {
        this.relateId = relateId;
    }

    public String getMacAddress() {
        return macAddress;
    }

    public void setMacAddress(String macAddress) {
        this.macAddress = macAddress;
    }

}
