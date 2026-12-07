package com.jieli.ai.glasses.tool.http.model;

import java.util.List;

/**
 * @ClassName: SubUserResponse
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/3/4 17:33
 */
public class SubUserResponse extends BaseResponse<List<SubUserResponse.SubUserInfo>> {
    public static class SubUserInfo {
        //用户id
        private int id;
        //用户名
        private String username;
        //头像
        private String avatar;
        //性别
        private int gender;
        //关系id
        private int relateId;
        //蓝牙地址
        private String mac;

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

        public int getRelateId() {
            return relateId;
        }

        public void setRelateId(int relateId) {
            this.relateId = relateId;
        }

        public String getMac() {
            return mac;
        }

        public void setMac(String mac) {
            this.mac = mac;
        }
    }


}
