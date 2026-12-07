package com.jieli.ai.glasses.tool.http.model;

import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

/**
 * @author : chensenhua
 * @e-mail : chensenhua@zh-jieli.com
 * @date : 3/8/21 2:56 PM
 * @desc : 回复基础结构
 */
public class BaseResponse<T> {
    private int code;
    private String msg;
    @SerializedName("data")
    private T t;


    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getT() {
        return t;
    }

    public void setT(T t) {
        this.t = t;
    }

    @Override
    public String toString() {
        return new GsonBuilder().create().toJson(this);
    }


}
