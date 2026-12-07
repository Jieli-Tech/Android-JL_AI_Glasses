package com.jieli.ai.glasses.tool.http.model;

/**
 * @ClassName: DestroyAccountParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/5/27 9:22
 */
public class DestroyAccountParam  {
        private String code;

        public DestroyAccountParam(String code) {
            this.code = code;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }
}
