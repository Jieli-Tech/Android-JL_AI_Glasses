package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: Error
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 11:31
 */
public class Error {
    private int code;       //错误主码
    private String message; //错误描述

    public Error() {
    }

    public Error(int code) {
        this.code = code;
    }

    public Error(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Override
    public String toString() {
        return "Error{" +
                "code=" + code +
                ", message='" + message + '\'' +
                '}';
    }
}
