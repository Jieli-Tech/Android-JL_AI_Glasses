package com.jieli.ai.glasses.tool.http.interfaces;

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
 * @ClassName: IHttpManager
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/13 11:24
 */
public interface IHttpManager {

    boolean isLoginSuccess();

    /**
     * 微信登录
     **/
    void wechatLogin(WeChatLoginParam weChatLoginParam, Callback<WeChatLoginResponse> callback);

    /**
     * 退出登录
     **/
    void exitLogin(Callback<Boolean> callback);


    /**
     * 刷新token
     **/
    void refreshToken(RefreshTokenParam refreshTokenParam, Callback<LoginResponse> callback);

    /**
     * 设置token
     **/
    void setToken(String token);

    /**
     * 获取token
     **/
    String getToken();

    /**
     * 获取已绑定设备列表
     **/
    void getBondedDevices(Callback<BondedDevicesResponse> callback);

    /**
     * 主用户绑定
     **/
    void masterBind(MasterBindParam masterBindParam, Callback<MasterBindResponse> callback);

    /**
     * 更新许可证
     **/
    void updateLicense(UpdateLicenseParam updateLicenseParam, Callback<UpdateLicenseResponse> callback);

    /**
     * 获取设备许可证
     **/
    void getDeviceLicense(DeviceLicenseParam deviceLicenseParam, Callback<DeviceLicenseResponse> callback);

    /**
     * 主用户解绑
     **/
    void masterUnbind(MasterUnbindParam masterUnbindParam, Callback<MasterUnbindResponse> callback);

    /**
     * 子用户解绑
     **/
    void subUnbind(SubUnbindParam subUnbindParam, Callback<SubUnbindResponse> callback);

    /**
     * 更新用户mac
     **/
    void updateMac(UpdateMacParam updateMacParam, Callback<UpdateMacResponse> callback);

    /**
     * 获取子用户列表
     **/
    void subUser(SubUserParam subUserParam, Callback<SubUserResponse> callback);

    /**
     * 获取用户信息
     **/
    void getUserInfo(Callback<UserInfoResponse> callback);


    /**
     * 更新用户信息
     **/
    void updateUserInfo(UpdateUserInfoParam updateUserInfoParam, Callback<UserInfoResponse> callback);

    /**
     * 主用户分享设备
     **/
    void shareDevice(ShareDeviceParam param, Callback<ShareDeviceResponse> callback);

    /**
     * 子用户绑定
     **/
    void subBind(SubBindParam param, Callback<SubBindResponse> callback);

    /**
     * 图形验证码
     **/
    void getImageVerificationCode(ImageVerificationInfoParam param, Callback<ImageVerificationCodeResponse> callback);

    /**
     * 发送验证码
     **/
    void sendSMSVerificationCode(SendSMSVerificationCodeParam param, Callback<BooleanResponse> callback);

    /**
     * 解绑微信
     */
    void unbindWechat(Callback<BooleanResponse> callback);

    /**
     * 绑定微信
     */
    void bindWechat(BindWeChatParam param, Callback<BooleanResponse> callback);

    /**
     * 解绑手机号
     */
    void unbindPhone(Callback<BooleanResponse> callback);

    /**
     * 绑定手机号
     */
    void bindPhone(BindPhoneParam param, Callback<BooleanResponse> callback);

    /**
     * 手机号注册
     */
    void registerPhone(RegisterPhoneParam param, Callback<LoginResponse> callback);

    /**
     * 账号密码登录
     */
    void loginByPhoneAndPassword(LoginByPhoneAndPasswordParam param, Callback<LoginResponse> callback);

    /**
     * 手机验证码登录
     */
    void loginByPhoneAndSMS(LoginByPhoneAndSMSParam param, Callback<LoginResponse> callback);

    /**
     * 忘记密码
     */
    void forgetPassword(ForgetPasswordParam param, Callback<BooleanResponse> callback);

    /**
     * 修改密码
     */
    void changePassword(ChangePasswordParam param, Callback<BooleanResponse> callback);

    /**
     * 修改手机号
     */
    void changeMobile(ChangeMobileParam param, Callback<BooleanResponse> callback);

    /**
     * 认证手机号,修改手机号之前
     */
    void authMobile(AuthMobileParam param, Callback<KeyResponse> callback);

    /**
     * 销毁账号
     */
    void destroyAccount(DestroyAccountParam param, Callback<BooleanResponse> callback);

    /**
     * 微信授权登录检查到未注册使用该接口注册
     */
    void registerByWxAuthKey(RegisterByWxAuthKeyParam param, Callback<LoginResponse> callback);

    /**
     * 检查手机号是否已注册
     */
    void checkMobileRegistered(CheckMobileRegisteredParam param, Callback<CheckMobileRegisteredResponse> callback);
}
