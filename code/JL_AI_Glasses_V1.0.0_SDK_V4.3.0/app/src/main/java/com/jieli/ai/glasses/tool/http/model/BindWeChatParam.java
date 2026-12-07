package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: BindWeChatParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/26 10:31
 */
public class BindWeChatParam {
    /**
     * 微信授权获取到的code
     */
    public String code;
    public String appUuid;

    public BindWeChatParam(String code, String appUuid) {
        this.code = code;
        this.appUuid = appUuid;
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
