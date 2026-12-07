package com.jieli.ai.glasses.tool.http;

import static android.content.Context.MODE_PRIVATE;

import android.content.Context;

//import com.jieli.ai.glasses.EBikeApplication;
//import com.jieli.ai.glasses.tool.constant.AppConstant;
import com.jieli.ai.glasses.GlassesApplication;
import com.jieli.ai.glasses.R;
import com.jieli.ai.glasses.tool.http.interfaces.Callback;
import com.jieli.ai.glasses.tool.http.interfaces.IHttpManager;
import com.jieli.ai.glasses.tool.http.model.AuthMobileParam;
import com.jieli.ai.glasses.tool.http.model.BaseResponse;
import com.jieli.ai.glasses.tool.http.model.BindPhoneParam;
import com.jieli.ai.glasses.tool.http.model.BindWeChatParam;
import com.jieli.ai.glasses.tool.http.model.BondedDevicesResponse;
import com.jieli.ai.glasses.tool.http.model.BooleanResponse;
import com.jieli.ai.glasses.tool.http.model.ChangeMobileParam;
import com.jieli.ai.glasses.tool.http.model.ChangePasswordParam;
import com.jieli.ai.glasses.tool.http.model.CheckMobileRegisteredParam;
import com.jieli.ai.glasses.tool.http.model.CheckMobileRegisteredResponse;
import com.jieli.ai.glasses.tool.http.model.DestroyAccountParam;
import com.jieli.ai.glasses.tool.http.model.DeviceLicenseParam;
import com.jieli.ai.glasses.tool.http.model.DeviceLicenseResponse;
import com.jieli.ai.glasses.tool.http.model.Error;
import com.jieli.ai.glasses.tool.http.model.ForgetPasswordParam;
import com.jieli.ai.glasses.tool.http.model.ImageVerificationCodeResponse;
import com.jieli.ai.glasses.tool.http.model.ImageVerificationInfoParam;
import com.jieli.ai.glasses.tool.http.model.KeyResponse;
import com.jieli.ai.glasses.tool.http.model.LoginByPhoneAndPasswordParam;
import com.jieli.ai.glasses.tool.http.model.LoginByPhoneAndSMSParam;
import com.jieli.ai.glasses.tool.http.model.LoginResponse;
import com.jieli.ai.glasses.tool.http.model.MasterBindParam;
import com.jieli.ai.glasses.tool.http.model.MasterBindResponse;
import com.jieli.ai.glasses.tool.http.model.MasterUnbindParam;
import com.jieli.ai.glasses.tool.http.model.MasterUnbindResponse;
import com.jieli.ai.glasses.tool.http.model.RefreshTokenParam;
import com.jieli.ai.glasses.tool.http.model.RegisterByWxAuthKeyParam;
import com.jieli.ai.glasses.tool.http.model.RegisterPhoneParam;
import com.jieli.ai.glasses.tool.http.model.SendSMSVerificationCodeParam;
import com.jieli.ai.glasses.tool.http.model.ShareDeviceParam;
import com.jieli.ai.glasses.tool.http.model.ShareDeviceResponse;
import com.jieli.ai.glasses.tool.http.model.SubBindParam;
import com.jieli.ai.glasses.tool.http.model.SubBindResponse;
import com.jieli.ai.glasses.tool.http.model.SubUnbindParam;
import com.jieli.ai.glasses.tool.http.model.SubUnbindResponse;
import com.jieli.ai.glasses.tool.http.model.SubUserParam;
import com.jieli.ai.glasses.tool.http.model.SubUserResponse;
import com.jieli.ai.glasses.tool.http.model.UpdateLicenseParam;
import com.jieli.ai.glasses.tool.http.model.UpdateLicenseResponse;
import com.jieli.ai.glasses.tool.http.model.UpdateMacParam;
import com.jieli.ai.glasses.tool.http.model.UpdateMacResponse;
import com.jieli.ai.glasses.tool.http.model.UpdateUserInfoParam;
import com.jieli.ai.glasses.tool.http.model.UserInfoResponse;
import com.jieli.ai.glasses.tool.http.model.WeChatLoginParam;
import com.jieli.ai.glasses.tool.http.model.WeChatLoginResponse;
import com.jieli.ai.glasses.tool.http.net.LoginApiService;
import com.jieli.ai.glasses.tool.http.net.HttpClient;
import com.jieli.ai.glasses.util.NetworkUtil;
import com.jieli.bluetooth.utils.JL_Log;
//import com.jieli.jl_ebike_flow.flow.constants.EBikeFlowError;

import java.io.IOException;
import java.lang.ref.WeakReference;

import retrofit2.Call;

/**
 * @ClassName: NetworkEBikeHttpManager
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 11:13
 */
public class NetworkEBikeHttpManager implements IHttpManager {
    private final String TAG = NetworkEBikeHttpManager.class.getSimpleName();
    private final LoginApiService apiService;
    private final HttpClient httpClient;
    private WeakReference<Context> contextWeakReference;
    private final String KEY_EBIKE_HTTP = "KEY_EBIKE_HTTP";

    private final String KEY_LOGIN_SUCCESS = "KEY_LOGIN_SUCCESS";
    private final String KEY_LAST_TOKEN_TIME = "KEY_LAST_TOKEN_TIME";
    private final long TOKEN_INVALID_TIME = 1000 * 60 * 60 * 24 * 3;
    private final long TOKEN_MIN_REFRESH_TIME = 1000 * 60 * 60 * 24;

    private boolean isLoginSuccess = false;
    private boolean isDebug = false;

    public NetworkEBikeHttpManager(Context context) {
        httpClient = new HttpClient(context);
        apiService = httpClient.create(LoginApiService.class);
        contextWeakReference = new WeakReference<>(context);
        isLoginSuccess = context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).getBoolean(KEY_LOGIN_SUCCESS, false);
        long lastTokenTime = context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).getLong(KEY_LAST_TOKEN_TIME, 0);
        long currentTime = System.currentTimeMillis();
        if (!isDebug) {// 非debug模式下，自动刷新token
            if (isLoginSuccess && (currentTime - lastTokenTime > TOKEN_MIN_REFRESH_TIME)) {
                //主动续期是「顺手做掉」，失败**不能静默**：续不上就得靠 TokenInterceptor 在 401 时
                //兜底，这条日志是唯一能看出「这次到底续没续上」的地方
                this.refreshToken(new RefreshTokenParam(), new Callback<LoginResponse>() {
                    @Override
                    public void onResult(LoginResponse result) {
                        JL_Log.i(TAG, "refreshToken", "proactive refresh success.");
                    }

                    @Override
                    public void onError(Error error) {
                        JL_Log.w(TAG, "refreshToken", "proactive refresh failed: " + error);
                    }
                });
            }
        }
    }

    @Override
    public boolean isLoginSuccess() {
        return isLoginSuccess;
    }

    @Override
    public void wechatLogin(WeChatLoginParam weChatLoginParam, Callback<WeChatLoginResponse> callback) {
/*
        retrofit2.Callback<WeChatLoginResponse> retrofitCallback = new retrofit2.Callback<WeChatLoginResponse>() {
            @Override
            public void onResponse(Call<WeChatLoginResponse> call, retrofit2.Response<WeChatLoginResponse> response) {
                if (response.isSuccessful() && response.body() != null) {
                    if (response.body().getCode() == 200 || response.body().getCode() == 0) {
                        callback.onResult(response.body());
                        isLoginSuccess = true;
                        long currentTime = System.currentTimeMillis();
                        Context context = contextWeakReference.get();
                        if (context != null) {
                            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                                    .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                                    .putLong(KEY_LAST_TOKEN_TIME, currentTime)
                                    .apply();
                        }
                    } else {
                        callback.onError(new Error(response.body().getCode(), response.body().getMsg()));
                    }
                } else {
                    callback.onError(new Error(response.code(), "Request failed with code: " + response.code()));
                }
            }

            @Override
            public void onFailure(Call<WeChatLoginResponse> call, Throwable t) {
                if (t instanceof IOException && t.getMessage().equals("Token expired")) {
                    // 处理token失效的情况，跳转到登录界面
                    showLoginActivity();
                } else {
                    callback.onError(new Error(EBikeFlowError.ERROR_OP_ERROR.getCode(), "Request failed with code: " + t.toString()));
                }
            }
        };
*/
        apiService.wechatLogin(weChatLoginParam).enqueue(this.createRetrofitCallback(callback));
    }

    @Override
    public void exitLogin(Callback<Boolean> callback) {
        isLoginSuccess = false;
        Context context = contextWeakReference.get();
        if (context != null) {
            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit().putBoolean(KEY_LOGIN_SUCCESS, false).commit();
        }
        httpClient.clearToken();
        httpClient.cleanCache();
        callback.onResult(true);
    }


    @Override
    public void refreshToken(RefreshTokenParam refreshTokenParam, Callback<LoginResponse> callback) {
       /* retrofit2.Callback<RefreshTokenResponse> retrofitCallback = new retrofit2.Callback<RefreshTokenResponse>() {
            @Override
            public void onResponse(Call<RefreshTokenResponse> call, Response<RefreshTokenResponse> response) {
                if (response.isSuccessful() && response.body() != null) {
                    if (response.body().getCode() == 200 || response.body().getCode() == 0) {
                        callback.onResult(response.body());
                        long currentTime = System.currentTimeMillis();
                        Context context = contextWeakReference.get();
                        if (context != null) {
                            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                                    .putLong(KEY_LAST_TOKEN_TIME, currentTime)
                                    .apply();
                        }
                    } else {
                        callback.onError(new Error(response.body().getCode(), response.body().getMsg()));
                    }
                } else {
                    callback.onError(new Error(response.code(), "Request failed with code: " + response.code()));
                }
            }

            @Override
            public void onFailure(Call<RefreshTokenResponse> call, Throwable t) {
                callback.onError(new Error(EBikeFlowError.ERROR_OP_ERROR.getCode(), "Request failed with code: " + t.toString()));
            }
        };*/
        apiService.refreshToken().enqueue(this.createRefreshTokenCallback(callback));
    }

    @Override
    public void setToken(String token) {
        httpClient.setToken(token);
        isLoginSuccess = true;
        Context context = contextWeakReference.get();
        if (context != null) {
            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                    .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                    .apply();
        }
    }

    @Override
    public String getToken() {
        return httpClient.getToken();
    }

    @Override
    public void getBondedDevices(Callback<BondedDevicesResponse> callback) {
        retrofit2.Callback<BondedDevicesResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.getBondedDevices().enqueue(retrofitCallback);
    }

    @Override
    public void masterBind(MasterBindParam masterBindParam, Callback<MasterBindResponse> callback) {
        retrofit2.Callback<MasterBindResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.masterBind(masterBindParam).enqueue(retrofitCallback);
    }

    @Override
    public void updateLicense(UpdateLicenseParam updateLicenseParam, Callback<UpdateLicenseResponse> callback) {
        retrofit2.Callback<UpdateLicenseResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.updateLicense(updateLicenseParam).enqueue(retrofitCallback);
    }

    @Override
    public void getDeviceLicense(DeviceLicenseParam deviceLicenseParam, Callback<DeviceLicenseResponse> callback) {
        retrofit2.Callback<DeviceLicenseResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.getDeviceLicense(deviceLicenseParam).enqueue(retrofitCallback);
    }

    @Override
    public void masterUnbind(MasterUnbindParam masterUnbindParam, Callback<MasterUnbindResponse> callback) {
        retrofit2.Callback<MasterUnbindResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.masterUnbind(masterUnbindParam).enqueue(retrofitCallback);
    }

    @Override
    public void subUnbind(SubUnbindParam subUnbindParam, Callback<SubUnbindResponse> callback) {
        retrofit2.Callback<SubUnbindResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.subUnbind(subUnbindParam).enqueue(retrofitCallback);
    }

    @Override
    public void updateMac(UpdateMacParam updateMacParam, Callback<UpdateMacResponse> callback) {
        retrofit2.Callback<UpdateMacResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.updateMac(updateMacParam).enqueue(retrofitCallback);
    }

    @Override
    public void subUser(SubUserParam subUserParam, Callback<SubUserResponse> callback) {
        retrofit2.Callback<SubUserResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.subUser(subUserParam).enqueue(retrofitCallback);
    }
//    @Override
//    public void updateUserInfo(UpdateUserInfoParam updateUserInfoParam, Callback<UserInfoResponse> callback);
//        retrofit2.Callback<UserInfoResponse> retrofitCallback = this.createRetrofitCallback(callback);
//        apiService.updateUserInfo(updateUserInfoParam).enqueue(retrofitCallback);
//    }

    @Override
    public void getUserInfo(Callback<UserInfoResponse> callback) {
        retrofit2.Callback<UserInfoResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.getUserInfo().enqueue(retrofitCallback);
    }

    @Override
    public void updateUserInfo(UpdateUserInfoParam updateUserInfoParam, Callback<UserInfoResponse> callback) {
        retrofit2.Callback<UserInfoResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.updateUserInfo(updateUserInfoParam).enqueue(retrofitCallback);
    }

    @Override
    public void shareDevice(ShareDeviceParam param, Callback<ShareDeviceResponse> callback) {
        retrofit2.Callback<ShareDeviceResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.shareDevice(param).enqueue(retrofitCallback);
    }

    @Override
    public void subBind(SubBindParam param, Callback<SubBindResponse> callback) {
        retrofit2.Callback<SubBindResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.subBind(param).enqueue(retrofitCallback);
    }

    @Override
    public void getImageVerificationCode(ImageVerificationInfoParam param, Callback<ImageVerificationCodeResponse> callback) {
        retrofit2.Callback<ImageVerificationCodeResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.getImageVerificationCode(param).enqueue(retrofitCallback);
    }

    @Override
    public void sendSMSVerificationCode(SendSMSVerificationCodeParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.sendSMSVerificationCode(param).enqueue(retrofitCallback);
    }

    @Override
    public void unbindWechat(Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.unbindWechat().enqueue(retrofitCallback);
    }

    @Override
    public void bindWechat(BindWeChatParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.bindWechat(param).enqueue(retrofitCallback);
    }

    @Override
    public void unbindPhone(Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.unbindPhone().enqueue(retrofitCallback);
    }

    @Override
    public void bindPhone(BindPhoneParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.bindPhone(param).enqueue(retrofitCallback);
    }

    @Override
    public void registerPhone(RegisterPhoneParam param, Callback<LoginResponse> callback) {
        apiService.registerPhone(param).enqueue(this.createLoginRetrofitCallback(callback));
    }

    @Override
    public void loginByPhoneAndPassword(LoginByPhoneAndPasswordParam param, Callback<LoginResponse> callback) {
        apiService.loginByPhoneAndPassword(param).enqueue(this.createLoginRetrofitCallback(callback));
    }

    @Override
    public void loginByPhoneAndSMS(LoginByPhoneAndSMSParam param, Callback<LoginResponse> callback) {
        apiService.loginByPhoneAndSMS(param).enqueue(this.createLoginRetrofitCallback(callback));
    }

    @Override
    public void forgetPassword(ForgetPasswordParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.forgetPassword(param).enqueue(retrofitCallback);
    }

    @Override
    public void changePassword(ChangePasswordParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.changePassword(param).enqueue(retrofitCallback);
    }

    @Override
    public void changeMobile(ChangeMobileParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.changeMobile(param).enqueue(retrofitCallback);
    }

    @Override
    public void authMobile(AuthMobileParam param, Callback<KeyResponse> callback) {
        retrofit2.Callback<KeyResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.authMobile(param).enqueue(retrofitCallback);
    }

    @Override
    public void destroyAccount(DestroyAccountParam param, Callback<BooleanResponse> callback) {
        retrofit2.Callback<BooleanResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.destroyAccount(param).enqueue(retrofitCallback);
    }

    @Override
    public void registerByWxAuthKey(RegisterByWxAuthKeyParam param, Callback<LoginResponse> callback) {
        retrofit2.Callback<LoginResponse> retrofitCallback = this.createLoginRetrofitCallback(callback);
        apiService.registerByWxAuthKey(param).enqueue(retrofitCallback);
    }

    @Override
    public void checkMobileRegistered(CheckMobileRegisteredParam param, Callback<CheckMobileRegisteredResponse> callback) {
        retrofit2.Callback<CheckMobileRegisteredResponse> retrofitCallback = this.createRetrofitCallback(callback);
        apiService.checkMobileRegistered(param).enqueue(retrofitCallback);
    }

    private retrofit2.Callback<LoginResponse> createLoginRetrofitCallback(Callback<LoginResponse> callback) {
        retrofit2.Callback<LoginResponse> retrofitCallback = new retrofit2.Callback<LoginResponse>() {
            @Override
            public void onResponse(Call<LoginResponse> call, retrofit2.Response<LoginResponse> response) {
                if (response.isSuccessful() && response.body() != null) {
                    if (response.body().getCode() == 200 || response.body().getCode() == 0) {
                        callback.onResult(response.body());
                        isLoginSuccess = true;
                        long currentTime = System.currentTimeMillis();
                        Context context = contextWeakReference.get();
                        if (context != null) {
                            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                                    .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                                    .putLong(KEY_LAST_TOKEN_TIME, currentTime)
                                    .apply();
                        }
                    } else {
                        callback.onError(new Error(response.body().getCode(), response.body().getMsg()));
                    }
                } else {
                    callback.onError(new Error(response.code(), "Request failed with code: " + response.code()));
                }
            }

            @Override
            public void onFailure(Call<LoginResponse> call, Throwable t) {
                if (t instanceof IOException && t.getMessage().equals("Token expired")) {
                    // 处理token失效的情况，跳转到登录界面
                    showLoginActivity();
                } else {
                    JL_Log.e(TAG, "onFailure", "request failed: " + t);
                    callback.onError(new Error(-1, getNetworkTip()));
                }
            }
        };
        return retrofitCallback;
    }

    /**
     * 续期专用回调
     *
     * 与 [createLoginRetrofitCallback] 只差一处，但很关键：**只有真的拿到新 token 才算成功**。
     * 那个方法按「HTTP 200 + code==0」就把 isLoginSuccess 置 true、把 KEY_LAST_TOKEN_TIME 刷成当前
     * 时间；续期接口若返回「成功但不带 accessToken」，旧 token 会被继续用下去，而下一次主动续期要再
     * 等 24 小时 —— 这期间每个请求都 401，最后被 TokenInterceptor 判成登录失效踢回登录页。
     */
    private retrofit2.Callback<LoginResponse> createRefreshTokenCallback(Callback<LoginResponse> callback) {
        retrofit2.Callback<LoginResponse> retrofitCallback = new retrofit2.Callback<LoginResponse>() {
            @Override
            public void onResponse(Call<LoginResponse> call, retrofit2.Response<LoginResponse> response) {
                if (response.isSuccessful() && response.body() != null
                        && (response.body().getCode() == 200 || response.body().getCode() == 0)) {
                    //token 由 TokenInterceptor 从同一个响应里解析并落盘，这里只是读结果
                    String newToken = httpClient.getToken();
                    if (newToken == null || newToken.isEmpty()) {
                        JL_Log.w(TAG, "refreshToken", "response has no accessToken, keep old token.");
                        callback.onError(new Error(-1, "No accessToken in refreshToken response."));
                        return;
                    }
                    isLoginSuccess = true;
                    long currentTime = System.currentTimeMillis();
                    Context context = contextWeakReference.get();
                    if (context != null) {
                        context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                                .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                                .putLong(KEY_LAST_TOKEN_TIME, currentTime)
                                .apply();
                    }
                    callback.onResult(response.body());
                } else {
                    callback.onError(new Error(response.code(), "Request failed with code: " + response.code()));
                }
            }

            @Override
            public void onFailure(Call<LoginResponse> call, Throwable t) {
                String message = t.getMessage();
                if (t instanceof IOException && message != null && message.equals("Token expired")) {
                    // 续期接口自己都失效了：这是「必须重新登录」，交给登出流程
                    JL_Log.w(TAG, "refreshToken", "refresh token expired, need login again");
                    if (isLoginSuccess) {
                        isLoginSuccess = false;
                        Context context = contextWeakReference.get();
                        if (context != null) {
                            context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                                    .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                                    .commit();
                        }
                        showLoginActivity();
                    }
                    return;
                }
                JL_Log.w(TAG, "refreshToken", "failed: " + t);
                callback.onError(new Error(-1, getNetworkTip()));
            }
        };
        return retrofitCallback;
    }

    private <T extends BaseResponse> retrofit2.Callback<T> createRetrofitCallback(Callback<T> callback) {
        retrofit2.Callback<T> retrofitCallback = new retrofit2.Callback<T>() {
            @Override
            public void onResponse(Call<T> call, retrofit2.Response<T> response) {
                handleResponse(response, callback);
            }

            @Override
            public void onFailure(Call<T> call, Throwable t) {
                handleFailure(t, callback);
            }
        };
        return retrofitCallback;
    }


    private <T extends BaseResponse> void handleResponse(retrofit2.Response<T> response, Callback<T> callback) {
        if (response.isSuccessful() && response.body() != null) {
            if (response.body().getCode() == 200 || response.body().getCode() == 0) {
                callback.onResult(response.body());
            } else {
                callback.onError(new Error(response.body().getCode(), response.body().getMsg()));
            }
        } else {
            callback.onError(new Error(response.code(), "Request failed with code: " + response.code()));
        }
    }

    private <T extends BaseResponse> void handleFailure(Throwable t, Callback<T> callback) {
        if (t instanceof IOException && t.getMessage().equals("Token expired")) {
            // 处理token失效的情况，跳转到登录界面
            JL_Log.w(TAG, "handleFailure", "token expired, need login again");
            if (isLoginSuccess) {
                isLoginSuccess = false;
                Context context = contextWeakReference.get();
                if (context != null) {
                    context.getSharedPreferences(KEY_EBIKE_HTTP, MODE_PRIVATE).edit()
                            .putBoolean(KEY_LOGIN_SUCCESS, isLoginSuccess)
                            .commit();
                }
                showLoginActivity();
            }
        } else {
            JL_Log.e(TAG, "handleFailure", "request failed: " + t);
            callback.onError(new Error(-1, getNetworkTip()));
        }
    }

    /**
     * 网络层失败的用户提示
     *
     * 请求根本没走通时（onFailure），别把「Request failed with code: java.net.UnknownHostException...」
     * 直接显示给用户——各页面都是直接展示 error.message。统一换成「没网 / 弱网」两句，
     * 原始异常只留日志。判据与 AI 对话、AI 翻译一致：先看有没有通路，VALIDATED 用来把
     * 「连着 WiFi 但出不去」也算成没有网络。
     */
    private String getNetworkTip() {
        Context context = contextWeakReference.get();
        if (context == null) {
            context = GlassesApplication.Companion.getApplication();
        }
        if (context == null) return "";
        boolean hasNetwork = NetworkUtil.INSTANCE.hasAvailableNetwork(context);
        boolean validated = hasNetwork && NetworkUtil.INSTANCE.isNetworkValidated(context);
        int resId = (!hasNetwork || !validated) ? R.string.tips_no_network : R.string.tips_network_error;
        return context.getString(resId);
    }

    private void showLoginActivity() {
        // 清空当前全部的activity栈
        GlassesApplication application =  GlassesApplication.Companion.getApplication();
        JL_Log.i(TAG, "showLoginActivity", "exitLogin, application : " + (application != null));
        if (application != null) {
            application.exitLogin();
        }
    }
}