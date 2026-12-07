package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ImageVerificationInfoParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:21
 */
public class ImageVerificationInfoParam {
    /**
     * 手机号字段，用于存储用户的电话号码
     */
    String phoneNumber;

    public ImageVerificationInfoParam(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    /**
     * 获取用户的电话号码
     *
     * @return 用户的电话号码
     */
    public String getPhoneNumber() {
        return phoneNumber;
    }

    /**
     * 设置用户的电话号码
     *
     * @param phoneNumber 用户的电话号码
     */
    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

}
