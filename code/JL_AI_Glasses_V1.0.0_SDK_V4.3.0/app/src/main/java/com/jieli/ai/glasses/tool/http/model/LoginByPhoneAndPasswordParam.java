package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: LoginByPhoneAndPasswordParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:36
 */
public class LoginByPhoneAndPasswordParam {
    /**
     * 账号密码登录
     *
     * @param {object} params 账号登录
     * @param {string} params.mobile 手机号码
     * @param {string} params.password 密码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    public String mobile;
    public String password;
    public String appUuid;

    public LoginByPhoneAndPasswordParam(String mobile, String password, String appUuid) {
        this.mobile = mobile;
        this.password = password;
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

    public String getAppUuid() {
        return appUuid;
    }

    public void setAppUuid(String appUuid) {
        this.appUuid = appUuid;
    }
}
