package com.jieli.ai.glasses.tool.http.net;

/**
 * @ClassName: ErrorCode
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/6/11 20:37
 */
public class ErrorCode {
    // 验证码相关
    public static final int VERIFY_CODE_ERROR = 100102;
    public static final int VERIFY_CODE_SEND_ERROR = 100103;

    // 用户相关
    public static final int USER_NOT_EXISTS = 100200;
    public static final int USER_ALREADY_EXISTS = 100201;
    public static final int USER_REGISTER_FAILED = 100202;
    public static final int USER_ACCOUNT_ERROR = 100203;
    public static final int USER_ERROR_PARSE_WX_INFO = 100204;

    // 应用相关
    public static final int APP_NOT_EXISTS = 100301;
    public static final int APP_ILLEGAL_UUID = 100302;
    public static final int APP_NOT_AUTH_TYPE = 100303;
    public static final int APP_AUTH_FAILED = 100304;

    // 设备相关
    public static final int APP_DEVICE_BIND_FAILED = 100400;
    public static final int APP_DEVICE_BINDED = 100401;
    public static final int APP_DEVICE_NOT_BINDED = 100402;
    public static final int APP_DEVICE_UNBIND_FAILED = 100403;
    public static final int APP_DEVICE_NOT_EXISTS = 100404;
    public static final int APP_DEVICE_SHARE_EXPIRE = 100405;
    public static final int APP_DEVICE_SUB_BINDED = 100406;
    public static final int APP_DEVICE_UNAUTHORIZED = 100407;
    public static final int APP_DEVICE_ERROR_UPDATE_LICENSE = 100408;

    // 其他错误
    public static final int UPDATE_ERROR = 100000;
    public static final int UNAUTHORIZED = 401;
    public static final int FORBIDDEN = 403;
    public static final int INTERNAL_SERVER_ERROR = 500;
}
