package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: CheckMobileRegisteredResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/6/11 17:15
 */
public class CheckMobileRegisteredResponse extends BaseResponse<CheckMobileRegisteredResponse.Data> {
    public static class Data {
        public boolean registered = false;
        public boolean bindWechat = false;
        public boolean bindMiniProgram=false;

        public boolean isRegistered() {
            return registered;
        }

        public void setRegistered(boolean registered) {
            this.registered = registered;
        }

        public boolean isBindWechat() {
            return bindWechat;
        }

        public void setBindWechat(boolean bindWechat) {
            this.bindWechat = bindWechat;
        }

        public boolean isBindMiniProgram() {
            return bindMiniProgram;
        }

        public void setBindMiniProgram(boolean bindMiniProgram) {
            this.bindMiniProgram = bindMiniProgram;
        }
        public boolean isBindAny() {
            return bindWechat || bindMiniProgram;
        }
    }
}
