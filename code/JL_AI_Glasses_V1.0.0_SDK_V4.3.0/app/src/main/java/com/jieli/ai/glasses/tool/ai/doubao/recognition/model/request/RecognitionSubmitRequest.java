package com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

/**
 * RecognitionSubmitRequest
 *
 * @author ZhangHuanMing
 * @desc 录音文件识别任务提交请求体
 * @since 2026/8/12
 */
public class RecognitionSubmitRequest {

    private static final Gson gson = new GsonBuilder().setLenient().create();

    /**
     * 音频信息
     */
    @SerializedName("audio")
    private final AudioInfo audio;

    /**
     * 识别请求配置
     */
    @SerializedName("request")
    private final RequestConfig request;

    public RecognitionSubmitRequest(AudioInfo audio, RequestConfig request) {
        this.audio = audio;
        this.request = request;
    }

    public AudioInfo getAudio() {
        return audio;
    }

    public RequestConfig getRequest() {
        return request;
    }

    @Override
    public String toString() {
        return gson.toJson(this);
    }

    /**
     * 音频信息
     */
    public static class AudioInfo {

        /**
         * 音频文件URL（必选）
         */
        @SerializedName("url")
        private final String url;

        /**
         * 音频格式：raw / wav / mp3 / ogg / pcm / spx / amr / aac / m4a（必选）
         */
        @SerializedName("format")
        private final String format;

        /**
         * 语种：zh-CN / en-US / ja-JP 等（可选）
         */
        @SerializedName("language")
        private String language;

        /**
         * 编码格式：raw / opus（可选，raw/pcm格式时需指定）
         */
        @SerializedName("codec")
        private String codec;

        /**
         * 采样率，默认 16000（可选）
         */
        @SerializedName("rate")
        private Integer rate;

        /**
         * 采样位深，默认 16（可选）
         */
        @SerializedName("bits")
        private Integer bits;

        /**
         * 声道数：1=单声道，2=立体声（可选）
         */
        @SerializedName("channel")
        private Integer channel;

        public AudioInfo(String url, String format) {
            this.url = url;
            this.format = format;
        }

        public AudioInfo setLanguage(String language) {
            this.language = language;
            return this;
        }

        public AudioInfo setCodec(String codec) {
            this.codec = codec;
            return this;
        }

        public AudioInfo setRate(Integer rate) {
            this.rate = rate;
            return this;
        }

        public AudioInfo setBits(Integer bits) {
            this.bits = bits;
            return this;
        }

        public AudioInfo setChannel(Integer channel) {
            this.channel = channel;
            return this;
        }

        public String getUrl() {
            return url;
        }

        public String getFormat() {
            return format;
        }

        public String getLanguage() {
            return language;
        }

        public String getCodec() {
            return codec;
        }

        public Integer getRate() {
            return rate;
        }

        public Integer getBits() {
            return bits;
        }

        public Integer getChannel() {
            return channel;
        }
    }

    /**
     * 识别请求配置
     */
    public static class RequestConfig {

        /**
         * 模型名称，固定为 "bigmodel"（必选）
         */
        @SerializedName("model_name")
        private final String modelName;

        /**
         * 是否开启说话人信息（可选，默认false）
         */
        @SerializedName("enable_speaker_info")
        private Boolean enableSpeakerInfo;

        /**
         * 是否显示分句信息（可选，默认false）
         */
        @SerializedName("show_utterances")
        private Boolean showUtterances;

        /**
         * 说话人分离版本：200 或 300（可选）
         */
        @SerializedName("ssd_version")
        private String ssdVersion;

        /**
         * 说话人分离模式：0=3人，1=5人（可选，ssd_version=200时有效）
         */
        @SerializedName("ssd_mode")
        private Integer ssdMode;

        /**
         * 是否开启ITN（可选，默认true）
         */
        @SerializedName("enable_itn")
        private Boolean enableItn;

        /**
         * 是否开启标点（可选，默认false）
         */
        @SerializedName("enable_punc")
        private Boolean enablePunc;

        /**
         * 是否开启DDC（可选，默认false）
         */
        @SerializedName("enable_ddc")
        private Boolean enableDdc;

        /**
         * 是否开启声道分离（可选，默认false）
         */
        @SerializedName("enable_channel_split")
        private Boolean enableChannelSplit;

        public RequestConfig(String modelName) {
            this.modelName = modelName;
        }

        public RequestConfig setEnableSpeakerInfo(Boolean enableSpeakerInfo) {
            this.enableSpeakerInfo = enableSpeakerInfo;
            return this;
        }

        public RequestConfig setShowUtterances(Boolean showUtterances) {
            this.showUtterances = showUtterances;
            return this;
        }

        public RequestConfig setSsdVersion(String ssdVersion) {
            this.ssdVersion = ssdVersion;
            return this;
        }

        public RequestConfig setSsdMode(Integer ssdMode) {
            this.ssdMode = ssdMode;
            return this;
        }

        public RequestConfig setEnableItn(Boolean enableItn) {
            this.enableItn = enableItn;
            return this;
        }

        public RequestConfig setEnablePunc(Boolean enablePunc) {
            this.enablePunc = enablePunc;
            return this;
        }

        public RequestConfig setEnableDdc(Boolean enableDdc) {
            this.enableDdc = enableDdc;
            return this;
        }

        public RequestConfig setEnableChannelSplit(Boolean enableChannelSplit) {
            this.enableChannelSplit = enableChannelSplit;
            return this;
        }

        public String getModelName() {
            return modelName;
        }

        public Boolean getEnableSpeakerInfo() {
            return enableSpeakerInfo;
        }

        public Boolean getShowUtterances() {
            return showUtterances;
        }

        public String getSsdVersion() {
            return ssdVersion;
        }

        public Integer getSsdMode() {
            return ssdMode;
        }

        public Boolean getEnableItn() {
            return enableItn;
        }

        public Boolean getEnablePunc() {
            return enablePunc;
        }

        public Boolean getEnableDdc() {
            return enableDdc;
        }

        public Boolean getEnableChannelSplit() {
            return enableChannelSplit;
        }
    }
}
