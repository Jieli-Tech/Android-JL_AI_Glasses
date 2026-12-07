package com.jieli.ai.glasses.tool.ai.doubao.recognition.model;

/**
 * @ClassName: TranscribeAudioParam
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/8/12 19:52
 */
public class TranscribeAudioParam {
    //原音频语言-必需
    private final String sourceLanguage;
    //翻译转写目标语言-非必需
    private final String targetLanguage;
    // 是否翻译转写 - 必须
    private final boolean translateEnabled;

    private TranscribeAudioParam(Builder builder) {
        this.sourceLanguage = builder.sourceLanguage;
        this.targetLanguage = builder.targetLanguage;
        this.translateEnabled = builder.translateEnabled;
    }

    public static class Builder {
        private String sourceLanguage;
        private String targetLanguage;
        private boolean translateEnabled = false;

        public Builder sourceLanguage(String sourceLanguage) {
            this.sourceLanguage = sourceLanguage;
            return this;
        }

        public Builder targetLanguage(String targetLanguage) {
            this.targetLanguage = targetLanguage;
            this.translateEnabled = targetLanguage != null && !targetLanguage.isEmpty();
            return this;
        }

        public Builder translateEnabled(boolean translateEnabled) {
            this.translateEnabled = translateEnabled;
            return this;
        }

        public TranscribeAudioParam build() {
            return new TranscribeAudioParam(this);
        }
    }


    public String getSourceLanguage() {
        return sourceLanguage;
    }

    public String getTargetLanguage() {
        return targetLanguage;
    }

    public boolean isTranslateEnabled() {
        return translateEnabled;
    }
}
