package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: RegisterPhoneParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:34
 */
public class RegisterPhoneParam {
    /**
     * 手机注册
     *
     * @param {object} params 手机注册
     * @param {string} params.code 短信验证码
     * @param {string} params.mobile 手机号码
     * @param {string} params.password 密码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    public String code;
    public String mobile;
    public String password;
    public String appUuid;

    public RegisterPhoneParam(String code, String mobile, String password, String appUuid) {
        this.code = code;
        this.mobile = mobile;
        this.password = password;
        this.appUuid = appUuid;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getAppUuid() {
        return appUuid;
    }

    public void setAppUuid(String appUuid) {
        this.appUuid = appUuid;
    }
}
