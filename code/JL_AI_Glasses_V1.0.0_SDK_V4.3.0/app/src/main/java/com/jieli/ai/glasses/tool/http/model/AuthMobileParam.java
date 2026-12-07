package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: AuthMobileParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/27 9:29
 */
public class AuthMobileParam {
    private String code;

    public AuthMobileParam(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }
}
