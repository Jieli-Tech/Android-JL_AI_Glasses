package com.jieli.ai.glasses.tool.ai.doubao.recognition.model.response;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

import java.util.List;

/**
 * RecognitionQueryResponse
 *
 * @author ZhangHuanMing
 * @desc 录音文件识别结果查询响应
 * @since 2026/8/12
 */
public class RecognitionQueryResponse {

    private static final Gson gson = new GsonBuilder().setLenient().create();

    /**
     * 识别结果列表
     */
    @SerializedName("result")
    private List<ResultItem> result;

    public List<ResultItem> getResult() {
        return result;
    }

    public void setResult(List<ResultItem> result) {
        this.result = result;
    }

    /**
     * 获取完整的识别文本（合并所有 result 的 text）
     */
    public String getFullText() {
        if (result == null || result.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (ResultItem item : result) {
            if (item.getText() != null && !item.getText().isEmpty()) {
                sb.append(item.getText());
            }
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return gson.toJson(this);
    }

    /**
     * 单条识别结果
     */
    public static class ResultItem {

        /**
         * 音频识别结果文本
         */
        @SerializedName("text")
        private String text;

        /**
         * 语音分句信息
         */
        @SerializedName("utterances")
        private List<Utterance> utterances;

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public List<Utterance> getUtterances() {
            return utterances;
        }

        public void setUtterances(List<Utterance> utterances) {
            this.utterances = utterances;
        }
    }

    /**
     * 语音分句信息
     */
    public static class Utterance {

        /**
         * 语音文本内容
         */
        @SerializedName("text")
        private String text;

        /**
         * 起始时间（毫秒）
         */
        @SerializedName("start_time")
        private Integer startTime;

        /**
         * 结束时间（毫秒）
         */
        @SerializedName("end_time")
        private Integer endTime;

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        public Integer getStartTime() {
            return startTime;
        }

        public void setStartTime(Integer startTime) {
            this.startTime = startTime;
        }

        public Integer getEndTime() {
            return endTime;
        }

        public void setEndTime(Integer endTime) {
            this.endTime = endTime;
        }
    }
}
