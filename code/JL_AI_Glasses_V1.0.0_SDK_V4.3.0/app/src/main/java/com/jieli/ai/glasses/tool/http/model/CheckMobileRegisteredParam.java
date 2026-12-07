package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: CheckMobileRegisteredParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/6/11 17:20
 */
public class CheckMobileRegisteredParam {
    /**
     * 检查手机号码的注册和绑定状态
     * @param {object} params 短信验证码
     * @param {string} params.mobile 新手机号码
     * @param {string} params.appUuid 应用UUID
     * @returns
     */
    private String mobile;
    private String appUuid;
    public CheckMobileRegisteredParam(String mobile, String appUuid){
        this.mobile = mobile;
        this.appUuid = appUuid;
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
