package com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

/**
 * StreamRecognitionParam
 *
 * @author ZhangHuanMing
 * @desc 流式语音识别参数，构建 WebSocket 首次 CLIENT_FULL_REQUEST 的 payload
 * @since 2026/8/12
 */
public class StreamRecognitionParam {

    private static final Gson gson = new GsonBuilder().setLenient().create();

    /**
     * 用户信息
     */
    @SerializedName("user")
    private final UserInfo user;

    /**
     * 音频配置
     */
    @SerializedName("audio")
    private final AudioInfo audio;

    /**
     * 请求配置
     */
    @SerializedName("request")
    private final RequestConfig request;

    public StreamRecognitionParam(UserInfo user, AudioInfo audio, RequestConfig request) {
        this.user = user;
        this.audio = audio;
        this.request = request;
    }

    @Override
    public String toString() {
        return gson.toJson(this);
    }

    /* ---------------------------------------- *
     * 用户信息
     * ---------------------------------------- */

    public static class UserInfo {
        @SerializedName("uid")
        private final String uid;

        public UserInfo(String uid) {
            this.uid = uid;
        }

        public String getUid() {
            return uid;
        }
    }

    /* ---------------------------------------- *
     * 音频配置
     * ---------------------------------------- */

    public static class AudioInfo {
        /**
         * 语音识别语种配置
         * <p>
         * 当 language 参数为空时，模型支持识别以下语种：
         * - 中文、英文、上海话、闽南话、四川话、陕西话、粤语
         * <p>
         * 中文普通话：zh-CN
         * 英语：en-US
         * 日语：ja-JP
         * 印尼语：id-ID
         * 西班牙语：es-MX
         * 葡萄牙语：pt-BR
         * 德语：de-DE
         * 法语：fr-FR
         * 韩语：ko-KR
         * 菲律宾语：fil-PH
         * 马来语：ms-MY
         * 泰语：th-TH
         * 阿拉伯语：ar-SA
         * 意大利语：it-IT
         * 孟加拉语：bn-BD
         * 希腊语：el-GR
         * 荷兰语：nl-NL
         * 俄语：ru-RU
         * 土耳其语：tr-TR
         * 越南语：vi-VN
         * 波兰语：pl-PL
         * 罗马尼亚语：ro-R0
         * 尼泊尔语：ne-NP
         * 乌克兰语：uk-UA
         * 粤语：yue-CN
         */
        @SerializedName("language")
        private String language;
        /**
         * 音频格式：wav / pcm / mp3 / ogg / aac
         */
        @SerializedName("format")
        private final String format;
        /**
         * 编码：raw / opus
         */
        @SerializedName("codec")
        private final String codec;
        /**
         * 采样率，默认 16000
         */
        @SerializedName("rate")
        private final int rate;
        /**
         * 采样位深，默认 16
         */
        @SerializedName("bits")
        private final int bits;
        /**
         * 声道数：1 单声道，2 立体声
         */
        @SerializedName("channel")
        private final int channel;

        public AudioInfo(String language, String format, String codec, int rate, int bits, int channel) {
            this.language = language;
            this.format = format;
            this.codec = codec;
            this.rate = rate;
            this.bits = bits;
            this.channel = channel;
        }

        /**
         * 默认 PCM 16k 16bit 单声道 (raw 未压缩 PCM 流, 无 WAV 头)
         * <p>流式发送原始 PCM 分片时应使用 format=pcm; 声明 wav 会让服务端按 WAV 容器解析而报格式错误(45000151)。</p>
         */
        public static AudioInfo pcm16000() {
            return new AudioInfo(null, "pcm", "raw", 16000, 16, 1);
        }

        /**
         * 默认 WAV 16k 16bit 单声道 (WAV 容器, 内部 pcm_s16le)
         */
        public static AudioInfo wav16000() {
            return new AudioInfo(null, "wav", "raw", 16000, 16, 1);
        }

        public static AudioInfo mp316000() {
            return new AudioInfo(null, "mp3", "raw", 16000, 8, 1);
        }

        public void setLanguage(String language) {
            this.language = language;
        }
    }

    /* ---------------------------------------- *
     * 请求配置
     * ---------------------------------------- */

    public static class RequestConfig {
        /**
         * 模型名称：bigmodel
         */
        @SerializedName("model_name")
        private final String modelName;

        /**
         * 启用说话人分离参数，默认为false
         */
        @SerializedName("enable_speaker_info")
        private Boolean enableSpeakerInfo;
        /**
         * 是否开启 ITN（逆文本正则化），默认 true
         */
        @SerializedName("enable_itn")
        private Boolean enableItn;
        /**
         * 是否开启标点，默认 true
         */
        @SerializedName("enable_punc")
        private Boolean enablePunc;
        /**
         * 是否开启 DDC，默认 true
         */
        @SerializedName("enable_ddc")
        private Boolean enableDdc;
        /**
         * 是否显示分句，默认 false
         */
        @SerializedName("show_utterances")
        private Boolean showUtterances;
        /**
         * 是否非流式模式
         */
        @SerializedName("enable_nonstream")
        private Boolean enableNonstream;
        /**
         * 指定 SSD 版本
         */
        @SerializedName("ssd_version")
        private String ssdVersion;

        /**
         * 是否开启vad
         */
        @SerializedName("vad_signal")
        private Boolean vadSignal;

        /**
         * 首部静音时间
         * <p>
         * 设置范围在1000-60000(单位为毫秒)之间,推荐常用值5000ms或10000ms
         * </p>
         */
        @SerializedName("start_silence_time")
        private Integer startSilenceTime;

        /**
         * 尾部静音时间
         */
        @SerializedName("vad_silence_time")
        private Integer vadSilenceTime;

        public RequestConfig(String modelName) {
            this.modelName = modelName;
        }

        public RequestConfig setEnableSpeakerInfo(Boolean v) {
            this.enableSpeakerInfo = v;
            return this;
        }

        public RequestConfig setEnableItn(Boolean v) {
            this.enableItn = v;
            return this;
        }

        public RequestConfig setEnablePunc(Boolean v) {
            this.enablePunc = v;
            return this;
        }

        public RequestConfig setEnableDdc(Boolean v) {
            this.enableDdc = v;
            return this;
        }

        public RequestConfig setShowUtterances(Boolean v) {
            this.showUtterances = v;
            return this;
        }

        public RequestConfig setEnableNonstream(Boolean v) {
            this.enableNonstream = v;
            return this;
        }

        public RequestConfig setSSDVersion(String v) {
            this.ssdVersion = v;
            return this;
        }

        public RequestConfig setVadSignal(Boolean vadSignal) {
            this.vadSignal = vadSignal;
            return this;
        }

        public RequestConfig setStartSilenceTime(Integer startSilenceTime) {
            this.startSilenceTime = startSilenceTime;
            return this;
        }

        public RequestConfig setVadSilenceTime(Integer vadSilenceTime) {
            this.vadSilenceTime = vadSilenceTime;
            return this;
        }

        /**
         * 默认流式配置
         */
        public static RequestConfig defaultStream() {
            return new RequestConfig("bigmodel")
                    .setEnableSpeakerInfo(true)
                    .setEnableItn(true)
                    .setEnablePunc(true)
                    .setEnableDdc(true)
                    .setEnableNonstream(true)
                    .setSSDVersion("200")
                    .setShowUtterances(true);
        }
    }
}
