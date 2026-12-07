package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: SendSMSVerificationCodeParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:22
 */
public class SendSMSVerificationCodeParam {

    /**
     * 发送短信验证码，手机登录，注册，找回密码，绑定中用到
     * @param {object} params 发送短信验证码
     * @param {string} params.mobile 手机号码
     * @param {string} params.key 图片验证码接口和验证码一起返回的key
     * @param {string} params.captcha 验证码
     * @returns
     */
    public String mobile;
    public String key;
    public String captcha;

    public SendSMSVerificationCodeParam(String mobile, String key, String captcha) {
        this.mobile = mobile;
        this.key = key;
        this.captcha = captcha;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getCaptcha() {
        return captcha;
    }

    public void setCaptcha(String captcha) {
        this.captcha = captcha;
    }
}
