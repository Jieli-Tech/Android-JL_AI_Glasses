package com.jieli.ai.glasses.tool.http.net;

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

import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.Header;
import retrofit2.http.POST;

/**
 * @ClassName: EBikeApiService
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 20:54
 */
public interface LoginApiService {
    @POST("JLEBike/v1/api/app/auth/wxAuthLogin")
    Call<WeChatLoginResponse> wechatLogin(@Body WeChatLoginParam weChatLoginParam);

    @POST("JLEBike/v1/api/app/auth/refreshToken")
    Call<LoginResponse> refreshToken();

    /**
     * 续期（显式带 jwt 头）
     *
     * 给「裸 client 续期」那条链路用：它没有 TokenInterceptor 帮忙加头，而服务端要靠旧 token
     * 认人。走主 client 的调用方继续用上面那个无参版本，别两个都加头。
     */
    @POST("JLEBike/v1/api/app/auth/refreshToken")
    Call<LoginResponse> refreshTokenWithToken(@Header("jwt") String token);

    @POST("JLEBike/v1/api/app/user/devices")
    Call<BondedDevicesResponse> getBondedDevices();

    @POST("JLEBike/v1/api/app/bind/masterBind")
    Call<MasterBindResponse> masterBind(@Body MasterBindParam masterBindParam);

    @POST("JLEBike/v1/api/app/bind/updateLicense")
    Call<UpdateLicenseResponse> updateLicense(@Body UpdateLicenseParam updateLicenseParam);

    @POST("JLEBike/v1/api/app/bind/license")
    Call<DeviceLicenseResponse> getDeviceLicense(@Body DeviceLicenseParam deviceLicenseParam);

    @POST("JLEBike/v1/api/app/bind/masterUnbind")
    Call<MasterUnbindResponse> masterUnbind(@Body MasterUnbindParam masterUnbindParam);

    @POST("JLEBike/v1/api/app/bind/subUnbind")
    Call<SubUnbindResponse> subUnbind(@Body SubUnbindParam subUnbindParam);

    @POST("JLEBike/v1/api/app/user/updateMac")
    Call<UpdateMacResponse> updateMac(@Body UpdateMacParam updateMacParam);

    @POST("JLEBike/v1/api/app/user/subUser")
    Call<SubUserResponse> subUser(@Body SubUserParam subUserParam);

    @POST("JLEBike/v1/api/app/user/info")
    Call<UserInfoResponse> getUserInfo();

    @POST("JLEBike/v1/api/app/bind/weChatShare")
    Call<ShareDeviceResponse> shareDevice(@Body ShareDeviceParam param);

    @POST("JLEBike/v1/api/app/bind/subBind")
    Call<SubBindResponse> subBind(@Body SubBindParam param);

    @POST("JLEBike/v1/api/app/auth/captcha")
    Call<ImageVerificationCodeResponse> getImageVerificationCode(@Body ImageVerificationInfoParam param);

    @POST("JLEBike/v1/api/app/auth/sendCode")
    Call<BooleanResponse> sendSMSVerificationCode(@Body SendSMSVerificationCodeParam param);

    @POST("JLEBike/v1/api/app/user/unbindWechat")
    Call<BooleanResponse> unbindWechat();

    @POST("JLEBike/v1/api/app/user/bindWechat")
    Call<BooleanResponse> bindWechat(@Body BindWeChatParam param);

    @POST("JLEBike/v1/api/app/user/unbindMobile")
    Call<BooleanResponse> unbindPhone();

    @POST("JLEBike/v1/api/app/user/bindMobile")
    Call<BooleanResponse> bindPhone(@Body BindPhoneParam param);

    @POST("JLEBike/v1/api/app/auth/registerByMobile")
    Call<LoginResponse> registerPhone(@Body RegisterPhoneParam param);

    @POST("JLEBike/v1/api/app/auth/loginByPassword")
    Call<LoginResponse> loginByPhoneAndPassword(@Body LoginByPhoneAndPasswordParam param);

    @POST("JLEBike/v1/api/app/auth/loginByMobile")
    Call<LoginResponse> loginByPhoneAndSMS(@Body LoginByPhoneAndSMSParam param);

    @POST("JLEBike/v1/api/app/auth/forgetPassword")
    Call<BooleanResponse> forgetPassword(@Body ForgetPasswordParam param);

    @POST("JLEBike/v1/api/app/user/changePassword")
    Call<BooleanResponse> changePassword(@Body ChangePasswordParam param);

    @POST("JLEBike/v1/api/app/user/changeMobile")
    Call<BooleanResponse> changeMobile(@Body ChangeMobileParam param);

    @POST("JLEBike/v1/api/app/user/authMobile")
    Call<KeyResponse> authMobile(@Body AuthMobileParam param);

    @POST("JLEBike/v1/api/app/user/destroyAccount")
    Call<BooleanResponse> destroyAccount(@Body DestroyAccountParam param);

    @POST("JLEBike/v1/api/app/auth/registerByWxAuthKey")
    Call<LoginResponse> registerByWxAuthKey(@Body RegisterByWxAuthKeyParam param);

    @POST("JLEBike/v1/api/app/auth/checkMobileRegistered")
    Call<CheckMobileRegisteredResponse> checkMobileRegistered(@Body CheckMobileRegisteredParam param);

    @POST("JLEBike/v1/api/app/user/changeUserInfo")
    Call<UserInfoResponse> updateUserInfo(@Body UpdateUserInfoParam updateUserInfoParam);
}
