package com.jieli.ai.glasses.tool.ai.doubao.recognition;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.ai.glasses.BuildConfig;
import com.jieli.ai.glasses.data.model.result.StateResult;
import com.jieli.ai.glasses.tool.record.constant.AudioRecognitionStatus;
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request.RecognitionSubmitRequest;
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.response.RecognitionSubmitResponse;
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.response.RecognitionQueryResponse;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.logging.HttpLoggingInterceptor;

/**
 * @ClassName: AudioFileRecognition
 * @Description: 音频文件识别（录音文件识别）
 * 基于豆包语音识别大模型API，支持提交音频URL进行离线识别并轮询获取结果
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/8/12 9:46
 */
public class AudioFileRecognition {

    /* ---------------------------------------- *
     * JSON / HTTP 工具
     * ---------------------------------------- */

    private static final Gson gson = new GsonBuilder().setLenient().create();
    private static final OkHttpClient httpClient = buildOkHttpClient();

    private static OkHttpClient buildOkHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS);
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(new HttpLoggingInterceptor()
                    .setLevel(HttpLoggingInterceptor.Level.BODY));
        }
        return builder.build();
    }

    /* ---------------------------------------- *
     * 录音文件识别配置
     * ---------------------------------------- */

    /** 操作码 */
    private static final int OP_RECOGNITION = 0x4012;
    /** 录音识别 - 任务提交地址 */
    private static final String RECOGNITION_SUBMIT_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit";
    /** 录音识别 - 结果查询地址 */
    private static final String RECOGNITION_QUERY_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/query";
    /** 豆包录音文件识别模型 2.0 */
    private static final String RECOGNITION_RESOURCE_SEEDASR = "volc.seedasr.auc";
    /** 豆包录音文件识别模型 1.0 */
    private static final String RECOGNITION_RESOURCE_BIGASR = "volc.bigasr.auc";
    /** 请求头 - API Key */
    private static final String HEADER_X_API_KEY = "X-Api-Key";
    /** 请求头 - 资源ID */
    private static final String HEADER_X_API_RESOURCE_ID = "X-Api-Resource-Id";
    /** 请求头 - 请求ID */
    private static final String HEADER_X_API_REQUEST_ID = "X-Api-Request-Id";
    /** 请求头 - 序列号 */
    private static final String HEADER_X_API_SEQUENCE = "X-Api-Sequence";
    /** 响应头 - 状态码 */
    private static final String HEADER_X_API_STATUS_CODE = "X-Api-Status-Code";
    /** 响应头 - 状态信息 */
    private static final String HEADER_X_API_MESSAGE = "X-Api-Message";
    /** 响应头 - 日志ID */
    private static final String HEADER_X_TT_LOGID = "X-Tt-Logid";
    /** 录音识别默认轮询间隔（毫秒） */
    private static final long RECOGNITION_POLL_INTERVAL = 3000L;
    /** 录音识别最大轮询次数 */
    private static final int RECOGNITION_MAX_POLL_COUNT = 200;

    private final String tag = getClass().getSimpleName();

    /**
     * 工作状态
     */
    private final StateResult<Wrapper> mWorkState;
    /**
     * 工作线程池
     */
    private ExecutorService mWorkPool;
    /**
     * UI处理线程
     */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /**
     * 轮询处理器
     */
    private final Handler pollHandler = new Handler(Looper.getMainLooper());

    /**
     * API Key（从火山引擎控制台获取）
     */
    private String apiKey;
    /**
     * 资源ID，默认使用豆包2.0模型
     */
    private String resourceId;
    /**
     * 当前任务ID
     */
    private String taskId;
    /**
     * 当前轮询次数
     */
    private int pollCount;
    /**
     * 是否用户停止
     */
    private boolean isUseStop;
    /**
     * 最大超时时间（毫秒），默认10分钟
     */
    private long timeoutMillis = 10 * 60 * 1000L;
    /**
     * 任务提交时间戳
     */
    private long submitTimestamp;

    /**
     * 轮询任务
     */
    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            queryRecognitionResult();
        }
    };

    public AudioFileRecognition() {
        mWorkState = new StateResult<>(OP_RECOGNITION, StateResult.STATE_WORKING, ErrorCode.ERR_NONE, null, null);
    }

    public boolean isWorking() {
        return mWorkState.getState() == StateResult.STATE_WORKING;
    }

    /**
     * 设置API Key
     */
    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    /**
     * 设置资源ID（模型版本）
     *
     * @param resourceId volc.seedasr.auc（2.0）或 volc.bigasr.auc（1.0）
     */
    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    /**
     * 设置超时时间
     *
     * @param timeoutMillis 超时时间（毫秒）
     */
    public void setTimeoutMillis(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * 提交音频文件进行识别
     *
     * @param request  识别请求参数
     * @param callback 结果回调
     */
    public void submit(@NonNull RecognitionSubmitRequest request, @NonNull OnRecognitionResultCallback callback) {
        if (isWorking()) {
            callback.onStop(ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS,
                    ErrorCode.code2Msg(ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS));
            return;
        }
        if (TextUtils.isEmpty(apiKey)) {
            callback.onStop(ErrorCode.SUB_ERR_PARAMETER, "API Key is empty.");
            return;
        }

        mWorkState.setState(StateResult.STATE_WORKING);
        mWorkState.setCode(0);
        mWorkState.setProgress(0f);
        mWorkState.setData(new Wrapper(request, callback));
        isUseStop = false;
        pollCount = 0;
        submitTimestamp = System.currentTimeMillis();

        callback.onStart();

        if (mWorkPool == null || mWorkPool.isShutdown()) {
            mWorkPool = Executors.newSingleThreadExecutor();
        }
        mWorkPool.submit(() -> submitTask(request));
    }

    /**
     * 停止识别（取消轮询）
     */
    public void stop() {
        if (isWorking()) {
            isUseStop = true;
        }
        pollHandler.removeCallbacks(pollRunnable);
        callbackStop(getCallback(), ErrorCode.ERR_NONE, "User stops recognition.");
    }

    /**
     * 提交音频识别任务
     */
    private void submitTask(RecognitionSubmitRequest request) {
        try {
            String requestId = UUID.randomUUID().toString();
            String body = request.toString();
            JL_Log.d(tag, "submitTask", "url: " + RECOGNITION_SUBMIT_URL
                    + ", \nbody: " + body);

            RequestBody requestBody = RequestBody.create(body,
                    MediaType.get("application/json; charset=utf-8"));
            Request httpRequest = new Request.Builder()
                    .url(RECOGNITION_SUBMIT_URL)
                    .post(requestBody)
                    .header(HEADER_X_API_KEY, apiKey)
                    .header(HEADER_X_API_RESOURCE_ID, getEffectiveResourceId())
                    .header(HEADER_X_API_REQUEST_ID, requestId)
                    .header(HEADER_X_API_SEQUENCE, "-1")
                    .build();

            try (Response response = httpClient.newCall(httpRequest).execute()) {
                String statusCode = response.header(HEADER_X_API_STATUS_CODE);
                String apiMessage = response.header(HEADER_X_API_MESSAGE);
                String logId = response.header(HEADER_X_TT_LOGID);
                JL_Log.d(tag, "submitTask", "statusCode: " + statusCode
                        + ", apiMessage: " + apiMessage + ", logId: " + logId);

                if (!response.isSuccessful()) {
                    callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "Submit failed, http code: " + response.code()
                                    + ", status: " + statusCode + ", msg: " + apiMessage);
                    return;
                }

                ResponseBody responseBody = response.body();
                String bodyString = responseBody != null ? responseBody.string() : null;
                JL_Log.d(tag, "submitTask", "response body: " + bodyString);

                if (TextUtils.isEmpty(bodyString)) {
                    callbackError(getCallback(), ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                            "Submit response body is empty.");
                    return;
                }

                try {
                    RecognitionSubmitResponse submitResponse = gson.fromJson(
                            bodyString, RecognitionSubmitResponse.class);
                    taskId = submitResponse.getTaskId();
                    if (TextUtils.isEmpty(taskId)) {
                        callbackError(getCallback(), ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT,
                                "No task_id in submit response.");
                        return;
                    }
                    JL_Log.i(tag, "submitTask", "taskId: " + taskId);

                    // 开始轮询
                    uiHandler.post(() -> {
                        pollCount = 0;
                        pollHandler.postDelayed(pollRunnable, RECOGNITION_POLL_INTERVAL);
                    });
                } catch (JsonSyntaxException e) {
                    callbackError(getCallback(), ErrorCode.SUB_ERR_PARSE_DATA,
                            "Failed to parse submit response: " + e.getMessage());
                }
            }
        } catch (Exception e) {
            JL_Log.w(tag, "submitTask", "Exception: " + e);
            callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Submit exception: " + e.getMessage());
        }
    }

    /**
     * 查询识别结果
     */
    private void queryRecognitionResult() {
        if (!isWorking() || TextUtils.isEmpty(taskId)) {
            return;
        }

        // 检查是否超时
        long elapsed = System.currentTimeMillis() - submitTimestamp;
        if (elapsed > timeoutMillis) {
            callbackError(getCallback(), ErrorCode.SUB_ERR_OP_FAILED,
                    "Recognition timeout after " + (elapsed / 1000) + "s.");
            return;
        }

        if (mWorkPool == null || mWorkPool.isShutdown()) {
            mWorkPool = Executors.newSingleThreadExecutor();
        }
        mWorkPool.submit(() -> {
            try {
                // 空JSON请求体
                RequestBody emptyBody = RequestBody.create("{}",
                        MediaType.get("application/json; charset=utf-8"));
                Request httpRequest = new Request.Builder()
                        .url(RECOGNITION_QUERY_URL)
                        .post(emptyBody)
                        .header(HEADER_X_API_KEY, apiKey)
                        .header(HEADER_X_API_RESOURCE_ID, getEffectiveResourceId())
                        .header(HEADER_X_API_REQUEST_ID, taskId)
                        .build();

                try (Response response = httpClient.newCall(httpRequest).execute()) {
                    String statusCode = response.header(HEADER_X_API_STATUS_CODE);
                    String apiMessage = response.header(HEADER_X_API_MESSAGE);
                    String logId = response.header(HEADER_X_TT_LOGID);
                    JL_Log.d(tag, "queryRecognitionResult",
                            "statusCode: " + statusCode + ", apiMessage: " + apiMessage
                                    + ", logId: " + logId + ", pollCount: " + pollCount);

                    if (!response.isSuccessful()) {
                        if (handleQueryStatusError(statusCode, apiMessage)) {
                            return;
                        }
                        callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                                "Query failed, http code: " + response.code()
                                        + ", status: " + statusCode + ", msg: " + apiMessage);
                        return;
                    }

                    // 读取响应体
                    ResponseBody responseBody = response.body();
                    String bodyString = responseBody != null ? responseBody.string() : null;

                    // 判断识别状态
                    if ("OK".equalsIgnoreCase(apiMessage)) {
                        // 识别成功
                        if (!TextUtils.isEmpty(bodyString)) {
                            try {
                                RecognitionQueryResponse queryResponse = gson.fromJson(
                                        bodyString, RecognitionQueryResponse.class);
                                uiHandler.post(() -> {
                                    OnRecognitionResultCallback cb = getCallback();
                                    if (cb != null) {
                                        cb.onRecognitionResult(queryResponse);
                                    }
                                });
                            } catch (JsonSyntaxException e) {
                                JL_Log.w(tag, "queryRecognitionResult",
                                        "Failed to parse result: " + e.getMessage());
                            }
                        }
                        callbackStop(getCallback(), ErrorCode.ERR_NONE, "Recognition completed.");
                        return;
                    }

                    // 检查是否在处理中
                    if (statusCode != null) {
                        try {
                            int code = Integer.parseInt(statusCode);
                            if (AudioRecognitionStatus.Companion.isProcessing(code)) {
                                // 继续轮询
                                uiHandler.post(() -> scheduleNextPoll());
                                return;
                            }
                            if (AudioRecognitionStatus.Companion.isClientError(code)
                                    || AudioRecognitionStatus.Companion.isServerError(code)) {
                                callbackError(getCallback(), ErrorCode.SUB_ERR_OP_FAILED,
                                        AudioRecognitionStatus.Companion.fromCode(code).getMessage());
                                return;
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }

                    // 其他情况，继续轮询
                    uiHandler.post(() -> scheduleNextPoll());
                }
            } catch (Exception e) {
                JL_Log.w(tag, "queryRecognitionResult", "Exception: " + e);
                // 网络异常时继续重试
                uiHandler.post(() -> scheduleNextPoll());
            }
        });
    }

    /**
     * 处理查询返回的错误状态码
     *
     * @return true 表示已处理错误并回调，false 表示需要继续处理
     */
    private boolean handleQueryStatusError(String statusCode, String message) {
        if (statusCode == null) {
            return false;
        }
        try {
            int code = Integer.parseInt(statusCode);
            if (AudioRecognitionStatus.Companion.isClientError(code)
                    || AudioRecognitionStatus.Companion.isServerError(code)) {
                AudioRecognitionStatus status = AudioRecognitionStatus.Companion.fromCode(code);
                callbackError(getCallback(), ErrorCode.SUB_ERR_OP_FAILED,
                        status.getMessage());
                return true;
            }
        } catch (NumberFormatException ignored) {
        }
        return false;
    }

    /**
     * 调度下一次轮询
     */
    private void scheduleNextPoll() {
        if (!isWorking()) {
            return;
        }

        pollCount++;
        if (pollCount > RECOGNITION_MAX_POLL_COUNT) {
            callbackError(getCallback(), ErrorCode.SUB_ERR_OP_FAILED,
                    "Recognition timeout after " + pollCount + " poll attempts.");
            return;
        }

        // 更新进度
        OnRecognitionResultCallback callback = getCallback();
        if (callback != null) {
            callback.onProgress(pollCount);
        }

        pollHandler.postDelayed(pollRunnable, RECOGNITION_POLL_INTERVAL);
    }

    /**
     * 获取有效的资源ID（默认使用2.0模型）
     */
    private String getEffectiveResourceId() {
        return TextUtils.isEmpty(resourceId)
                ? RECOGNITION_RESOURCE_SEEDASR : resourceId;
    }

    @Nullable
    private OnRecognitionResultCallback getCallback() {
        Wrapper wrapper = mWorkState.getData();
        return wrapper != null ? wrapper.getCallback() : null;
    }

    /**
     * 回调错误
     */
    private void callbackError(@Nullable OnRecognitionResultCallback callback,
                               int code, String message) {
        if (callback == null) {
            return;
        }
        if (mWorkState.getState() != StateResult.STATE_WORKING) {
            return;
        }
        JL_Log.w(tag, "callbackError", "code: " + code + ", msg: " + message);
        uiHandler.post(() -> {
            OnRecognitionResultCallback cb = getCallback();
            if (cb != null) {
                cb.onError(code, message);
            }
        });
        callbackStop(callback, code, message);
    }

    /**
     * 回调结束
     */
    private void callbackStop(@Nullable OnRecognitionResultCallback callback,
                              int code, String message) {
        if (mWorkState.getState() == StateResult.STATE_STOP) {
            JL_Log.w(tag, "callbackStop", "state is already stopped.");
            return;
        }
        if (isUseStop) {
            code = ErrorCode.ERR_NONE;
            message = "User stops recognition.";
            isUseStop = false;
        }
        JL_Log.i(tag, "callbackStop", "code: " + code + ", msg: " + message);
        mWorkState.setState(StateResult.STATE_STOP);
        mWorkState.setCode(code);
        mWorkState.setMessage(message);

        pollHandler.removeCallbacks(pollRunnable);

        if (mWorkPool != null && !mWorkPool.isShutdown()) {
            mWorkPool.shutdownNow();
            mWorkPool = null;
        }

        if (callback != null) {
            callback.onStop(code, message);
        }
    }

    /**
     * 内部包装类，保存请求和回调
     */
    private static class Wrapper {
        @NonNull
        private final RecognitionSubmitRequest request;
        @NonNull
        private final OnRecognitionResultCallback callback;

        Wrapper(@NonNull RecognitionSubmitRequest request,
                @NonNull OnRecognitionResultCallback callback) {
            this.request = request;
            this.callback = callback;
        }

        @NonNull
        public RecognitionSubmitRequest getRequest() {
            return request;
        }

        @NonNull
        public OnRecognitionResultCallback getCallback() {
            return callback;
        }
    }
}
