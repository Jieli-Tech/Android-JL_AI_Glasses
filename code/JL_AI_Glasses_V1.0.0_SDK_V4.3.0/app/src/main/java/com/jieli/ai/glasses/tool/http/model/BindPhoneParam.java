package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: BindPhoneParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:33
 */
public class BindPhoneParam {
    /**
     * 绑定手机号码
     * @param {object} params 授权登录
     * @param {string} params.mobile 手机号码
     * @param {string} params.password 密码
     * @param {string} params.code 短信验证码
     * @returns
     */
    public String mobile;
    public String code;
    public String password;

    public BindPhoneParam(String mobile, String code, String password) {
        this.mobile = mobile;
        this.code = code;
        this.password = password;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
