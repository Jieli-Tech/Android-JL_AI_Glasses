package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: LoginByPhoneAndSMSParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:38
 */
public class LoginByPhoneAndSMSParam {
    /**
     * 手机验证码登录
     *
     * @param {object} params 手机登录
     * @param {string} params.code 短信验证码
     * @param {string} params.mobile 手机号码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    public String code;
    public String mobile;
    public String appUuid;

    public LoginByPhoneAndSMSParam(String code, String mobile, String appUuid) {
        this.code = code;
        this.mobile = mobile;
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

    public String getAppUuid() {
        return appUuid;
    }

    public void setAppUuid(String appUuid) {
        this.appUuid = appUuid;
    }
}
