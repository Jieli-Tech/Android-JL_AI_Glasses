package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: ChangeMobileParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/27 9:20
 */
public class ChangeMobileParam  {
        private String key;
        private String mobile;
        private String code;

        public ChangeMobileParam(String key, String mobile, String code) {
            this.key = key;
            this.mobile = mobile;
            this.code = code;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public String getMobile() {
            return mobile;
        }

        public void setMobile(String mobile) {
            this.mobile = mobile;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }
}
