package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ChangePasswordParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/27 9:14
 */
public class ChangePasswordParam  {
        private String oldPass;
        private String newPass;

        public ChangePasswordParam(String oldPass, String newPass) {
            this.oldPass = oldPass;
            this.newPass = newPass;
        }

        public String getOldPass() {
            return oldPass;
        }

        public void setOldPass(String oldPass) {
            this.oldPass = oldPass;
        }

        public String getNewPass() {
            return newPass;
        }

        public void setNewPass(String newPass) {
            this.newPass = newPass;
        }
}
