package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: UpdateUserInfoParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/7/23 11:28
 */
public class UpdateUserInfoParam {
    private String username;
    private String avatar;
    private int gender;

    public UpdateUserInfoParam(String username, String avatar, int gender) {
        this.username = username;
        this.avatar = avatar;
        this.gender = gender;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getAvatar() {
        return avatar;
    }

    public void setAvatar(String avatar) {
        this.avatar = avatar;
    }

    public int getGender() {
        return gender;
    }

    public void setGender(int gender) {
        this.gender = gender;
    }

}
