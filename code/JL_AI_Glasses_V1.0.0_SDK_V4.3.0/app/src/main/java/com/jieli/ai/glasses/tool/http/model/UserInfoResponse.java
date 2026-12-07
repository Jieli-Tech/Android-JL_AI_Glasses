package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: UserInfoResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/5 14:17
 */
public class UserInfoResponse extends BaseResponse<UserInfoResponse.UserInfo> {
    public static class UserInfo {
        private int id;
        private String username;
        private String avatar;
        private int gender;
        private String mac;
        private String mobile;
        private String wxAppOpenid;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getAvatar() {
            return avatar;
        }

        public void setAvatar(String avatar) {
            this.avatar = avatar;
        }

        public int getGender() {
            return gender;
        }

        public void setGender(int gender) {
            this.gender = gender;
        }

        public String getMac() {
            return mac;
        }

        public void setMac(String mac) {
            this.mac = mac;
        }

        public String getMobile() {
            return mobile;
        }

        public void setMobile(String mobile) {
            this.mobile = mobile;
        }

        public String getWxAppOpenid() {
            return wxAppOpenid;
        }

        public void setWxAppOpenid(String wxAppOpenid) {
            this.wxAppOpenid = wxAppOpenid;
        }
    }
}
