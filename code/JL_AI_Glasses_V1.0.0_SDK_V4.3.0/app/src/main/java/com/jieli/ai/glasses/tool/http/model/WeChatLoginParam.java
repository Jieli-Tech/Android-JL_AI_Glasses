package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: WeChatLoginParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 11:26
 */
public class WeChatLoginParam {
    private String code;
    private String appUuid;
    private Boolean notAutoRegister;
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

    public Boolean getNotAutoRegister() {
        return notAutoRegister;
    }

    public void setNotAutoRegister(Boolean notAutoRegister) {
        this.notAutoRegister = notAutoRegister;
    }
}
