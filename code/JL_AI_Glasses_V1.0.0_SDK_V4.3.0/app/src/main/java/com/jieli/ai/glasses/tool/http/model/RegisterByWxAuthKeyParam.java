package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: RegisterByWxAuthKeyParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/6/11 17:12
 */
public class RegisterByWxAuthKeyParam {
    /**
     * 微信授权登录检查到未注册使用该接口注册
     * @param {object} params 授权登录后获取key的注册方式
     * @param {string} params.key key
     * @param {string} params.code 短信验证码
     * @param {string} params.mobile 手机号码
     * @param {string} params.password 密码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    private String key;
    private String code;
    private String mobile;
    private String password;
    private String appUuid;
    public RegisterByWxAuthKeyParam(String key, String code, String mobile, String password, String appUuid) {
        this.key = key;
        this.code = code;
        this.mobile = mobile;
        this.password = password;
        this.appUuid = appUuid;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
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
