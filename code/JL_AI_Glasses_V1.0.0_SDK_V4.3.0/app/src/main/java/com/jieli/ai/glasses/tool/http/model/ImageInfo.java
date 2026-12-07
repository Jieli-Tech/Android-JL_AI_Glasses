package com.jieli.ai.glasses.tool.http.model;

import androidx.annotation.NonNull;

import com.google.gson.GsonBuilder;

/**
 * Base64Data
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 图像信息
 * @since 2024/7/26
 */
public class ImageInfo {

    /**
     * base64数据内容
     */
    private String base64;
    /**
     * 标识码
     */
    private String code;
    /**
     * 图像类型
     */
    private String type;
    /**
     * 内容数值
     */
    private String value;
    /**
     * 更新时间
     */
    private String updateTime;

    public String getBase64() {
        return base64;
    }

    public void setBase64(String base64) {
        this.base64 = base64;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
    }

    public String getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(String updateTime) {
        this.updateTime = updateTime;
    }

    @NonNull
    @Override
    public String toString() {
        return new GsonBuilder().create().toJson(this);
    }
}
