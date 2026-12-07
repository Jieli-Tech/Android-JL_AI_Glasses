package com.jieli.ai.glasses.tool.ai.doubao.recognition.model.response;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;

/**
 * RecognitionSubmitResponse
 *
 * @author ZhangHuanMing
 * @desc 录音文件识别任务提交响应
 * @since 2026/8/12
 */
public class RecognitionSubmitResponse {

    private static final Gson gson = new GsonBuilder().setLenient().create();

    /**
     * 任务ID，用于后续查询识别结果
     */
    @SerializedName("task_id")
    private String taskId;

    /**
     * 服务端返回的 logid
     */
    @SerializedName("log_id")
    private String logId;

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String taskId) {
        this.taskId = taskId;
    }

    public String getLogId() {
        return logId;
    }

    public void setLogId(String logId) {
        this.logId = logId;
    }

    @Override
    public String toString() {
        return gson.toJson(this);
    }
}
