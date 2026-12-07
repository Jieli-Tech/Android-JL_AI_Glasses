package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ForgetPasswordParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:38
 */
public class ForgetPasswordParam {
    /**
     * 忘记密码
     *
     * @param {object} params 找回密码
     * @param {string} params.mobile 手机号码
     * @param {string} params.password 新密码
     * @param {string} params.code 短信验证码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    public String mobile;
    public String password;
    public String code;
    public String appUuid;

    public ForgetPasswordParam(String mobile, String password, String code, String appUuid) {
        this.mobile = mobile;
        this.password = password;
        this.code = code;
        this.appUuid = appUuid;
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

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getAppUuid() {
        return appUuid;
    }

    public void setAppUuid(String appUuid) {
        this.appUuid = appUuid;
    }
}
