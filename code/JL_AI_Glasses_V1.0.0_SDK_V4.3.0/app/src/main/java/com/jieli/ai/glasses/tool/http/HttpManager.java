package com.jieli.ai.glasses.tool.http;

import android.annotation.SuppressLint;
import android.content.Context;

import com.jieli.ai.glasses.tool.http.interfaces.Callback;
import com.jieli.ai.glasses.tool.http.interfaces.IHttpManager;
import com.jieli.ai.glasses.tool.http.model.AuthMobileParam;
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

/**
 * @ClassName: EBikeHttpManager
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 10:20
 */
public class HttpManager implements IHttpManager {
    @SuppressLint("StaticFieldLeak")
    private volatile static HttpManager instance;
    static IHttpManager iHttpManager;

    public static void init(Context context) {
//        if (isLocalMode) {
//            iHttpManager = new LocalEBikeHttpManager(context);
//        } else {
        iHttpManager = new NetworkEBikeHttpManager(context);
//        }
    }

    public static HttpManager getInstance() {
        if (null == instance) {
            synchronized (HttpManager.class) {
                if (null == instance) {
                    instance = new HttpManager();
                }
            }
        }
        return instance;
    }

    @Override
    public boolean isLoginSuccess() {
        return iHttpManager.isLoginSuccess();
    }

    @Override
    public void wechatLogin(WeChatLoginParam weChatLoginParam, Callback<WeChatLoginResponse> callback) {
        iHttpManager.wechatLogin(weChatLoginParam, callback);
    }

    @Override
    public void exitLogin(Callback<Boolean> callback) {
        iHttpManager.exitLogin(callback);
    }

    @Override
    public void refreshToken(RefreshTokenParam refreshTokenParam, Callback<LoginResponse> callback) {
        iHttpManager.refreshToken(refreshTokenParam, callback);
    }

    @Override
    public void setToken(String token) {
        iHttpManager.setToken(token);
    }

    @Override
    public String getToken() {
        return iHttpManager.getToken();
    }

    @Override
    public void getBondedDevices(Callback<BondedDevicesResponse> callback) {
        iHttpManager.getBondedDevices(callback);
    }

    @Override
    public void masterBind(MasterBindParam masterBindParam, Callback<MasterBindResponse> callback) {
        iHttpManager.masterBind(masterBindParam, callback);
    }

    @Override
    public void updateLicense(UpdateLicenseParam updateLicenseParam, Callback<UpdateLicenseResponse> callback) {
        iHttpManager.updateLicense(updateLicenseParam, callback);
    }

    @Override
    public void getDeviceLicense(DeviceLicenseParam deviceLicenseParam, Callback<DeviceLicenseResponse> callback) {
        iHttpManager.getDeviceLicense(deviceLicenseParam, callback);
    }

    @Override
    public void masterUnbind(MasterUnbindParam masterUnbindParam, Callback<MasterUnbindResponse> callback) {
        iHttpManager.masterUnbind(masterUnbindParam, callback);

    }

    @Override
    public void subUnbind(SubUnbindParam subUnbindParam, Callback<SubUnbindResponse> callback) {
        iHttpManager.subUnbind(subUnbindParam, callback);
    }

    @Override
    public void updateMac(UpdateMacParam updateMacParam, Callback<UpdateMacResponse> callback) {
        iHttpManager.updateMac(updateMacParam, callback);
    }

    @Override
    public void subUser(SubUserParam subUserParam, Callback<SubUserResponse> callback) {
        iHttpManager.subUser(subUserParam, callback);
    }

    @Override
    public void getUserInfo(Callback<UserInfoResponse> callback) {
        iHttpManager.getUserInfo(callback);
    }

    @Override
    public void updateUserInfo(UpdateUserInfoParam updateUserInfoParam, Callback<UserInfoResponse> callback) {
        iHttpManager.updateUserInfo(updateUserInfoParam, callback);
    }

    @Override
    public void shareDevice(ShareDeviceParam param, Callback<ShareDeviceResponse> callback) {
        iHttpManager.shareDevice(param, callback);
    }

    @Override
    public void subBind(SubBindParam param, Callback<SubBindResponse> callback) {
        iHttpManager.subBind(param, callback);
    }

    @Override
    public void getImageVerificationCode(ImageVerificationInfoParam param, Callback<ImageVerificationCodeResponse> callback) {
        iHttpManager.getImageVerificationCode(param, callback);
    }

    @Override
    public void sendSMSVerificationCode(SendSMSVerificationCodeParam param, Callback<BooleanResponse> callback) {
        iHttpManager.sendSMSVerificationCode(param, callback);
    }

    @Override
    public void unbindWechat(Callback<BooleanResponse> callback) {
        iHttpManager.unbindWechat(callback);
    }

    @Override
    public void bindWechat(BindWeChatParam param, Callback<BooleanResponse> callback) {
        iHttpManager.bindWechat(param, callback);
    }

    @Override
    public void unbindPhone(Callback<BooleanResponse> callback) {
        iHttpManager.unbindPhone(callback);
    }

    @Override
    public void bindPhone(BindPhoneParam param, Callback<BooleanResponse> callback) {
        iHttpManager.bindPhone(param, callback);
    }

    @Override
    public void registerPhone(RegisterPhoneParam param, Callback<LoginResponse> callback) {
        iHttpManager.registerPhone(param, callback);
    }

    @Override
    public void loginByPhoneAndPassword(LoginByPhoneAndPasswordParam param, Callback<LoginResponse> callback) {
        iHttpManager.loginByPhoneAndPassword(param, callback);
    }

    @Override
    public void loginByPhoneAndSMS(LoginByPhoneAndSMSParam param, Callback<LoginResponse> callback) {
        iHttpManager.loginByPhoneAndSMS(param, callback);
    }

    @Override
    public void forgetPassword(ForgetPasswordParam param, Callback<BooleanResponse> callback) {
        iHttpManager.forgetPassword(param, callback);
    }

    @Override
    public void changePassword(ChangePasswordParam param, Callback<BooleanResponse> callback) {
        iHttpManager.changePassword(param, callback);
    }

    @Override
    public void changeMobile(ChangeMobileParam param, Callback<BooleanResponse> callback) {
        iHttpManager.changeMobile(param, callback);
    }

    @Override
    public void authMobile(AuthMobileParam param, Callback<KeyResponse> callback) {
        iHttpManager.authMobile(param, callback);
    }

    @Override
    public void destroyAccount(DestroyAccountParam param, Callback<BooleanResponse> callback) {
        iHttpManager.destroyAccount(param, callback);
    }

    @Override
    public void registerByWxAuthKey(RegisterByWxAuthKeyParam param, Callback<LoginResponse> callback) {
        iHttpManager.registerByWxAuthKey(param, callback);
    }

    @Override
    public void checkMobileRegistered(CheckMobileRegisteredParam param, Callback<CheckMobileRegisteredResponse> callback) {
        iHttpManager.checkMobileRegistered(param, callback);
    }
}
