package com.jieli.ai.glasses.tool.ai.doubao.recognition;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.jieli.ai.glasses.BuildConfig;
import com.jieli.bluetooth.constant.ErrorCode;
import com.jieli.bluetooth.utils.JL_Log;
import com.jieli.ai.glasses.data.model.result.StateResult;
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.request.StreamRecognitionParam;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.logging.HttpLoggingInterceptor;
import okio.ByteString;

/**
 * @ClassName: AudioStreamRecognition
 * @Description: 音频流式识别（流式语音识别）
 * 通过 WebSocket 连接豆包流式 ASR 接口，实时发送音频数据并接收增量识别结果。
 * 协议参考豆包语音 SAUC WebSocket 二进制协议。
 * @Author: ZhangHuanMing
 * @CreateDate: 2026/8/12 14:30
 */
public class AudioStreamRecognition {

    /* ---------------------------------------- *
     * 二进制协议常量
     * ---------------------------------------- */

    /**
     * 协议版本 + 头部长度：version=1, header_size=1 (4 bytes)
     */
    private static final byte HEADER_BYTE_0 = (byte) 0x11;
    /**
     * 序列化方式 JSON + 压缩方式 GZIP
     */
    private static final byte HEADER_BYTE_2 = (byte) 0x11;
    /**
     * 保留字节
     */
    private static final byte HEADER_BYTE_3 = (byte) 0x00;

    /**
     * 消息类型：客户端完整请求
     */
    private static final int MSG_CLIENT_FULL_REQUEST = 0b0001;
    /**
     * 消息类型：客户端纯音频请求
     */
    private static final int MSG_CLIENT_AUDIO_ONLY = 0b0010;
    /**
     * 消息类型：服务端完整响应
     */
    private static final int MSG_SERVER_FULL_RESPONSE = 0b1001;
    /**
     * 消息类型：服务端错误响应
     */
    private static final int MSG_SERVER_ERROR_RESPONSE = 0b1111;

    /**
     * 标记位：正序（无特殊标记）
     */
    private static final int FLAG_POS_SEQUENCE = 0b0001;
    /**
     * 标记位：末尾包（负序）
     */
    private static final int FLAG_NEG_WITH_SEQUENCE = 0b0011;

    /**
     * 操作码
     */
    private static final int OP_STREAM_RECOGNITION = 0x4013;

    /* ---------------------------------------- *
     * JSON / HTTP 工具
     * ---------------------------------------- */

    private static final Gson gson = new GsonBuilder().setLenient().create();
    private static final OkHttpClient httpClient = buildOkHttpClient();

    private static OkHttpClient buildOkHttpClient() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS);
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(new HttpLoggingInterceptor()
                    .setLevel(HttpLoggingInterceptor.Level.BODY));
        }
        return builder.build();
    }
    /* ---------------------------------------- *
     * 成员变量
     * ---------------------------------------- */

    private final String tag = getClass().getSimpleName();
    private final StateResult<Wrapper> mWorkState;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private WebSocket mWebSocket;
    private ExecutorService mWorkPool;
    private String apiKey;
    private String resourceId = "volc.seedasr.sauc.duration";
    /**
     * WebSocket 地址，默认流式输入模式
     * 可选：bigmodel / bigmodel_async / bigmodel_nostream
     */
    private String wsUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream";
    private int seq;
    private boolean isUseStop;

    /**
     * WebSocket 是否已真正建立连接且已发出 init 配置(FullClientRequest)。
     * <p>
     * 不能用 {@code mWebSocket != null} 判断: OkHttp 的 {@code newWebSocket()} 会同步返回句柄,
     * 但连接要到 {@code onOpen} 才建立。若在此之前直接 send 音频, OkHttp 会把音频包排队,
     * 在 onOpen 后先于 init 刷出, 服务端收到「音频在 init 之前」的乱序流 → 报 45000000。
     * 故 init 发出前音频一律进 {@link #pendingAudioSegments} 暂存, onOpen 里发完 init 再补发。
     */
    private volatile boolean connected = false;

    /**
     * 连接未建立期间的暂存音频 (懒连接约几百ms才就绪, 期间设备已开始上行, 暂存避免首包丢失)
     * <p>
     * 存的是 {@link PendingAudio} 而不是裸 byte[]: 端点末包({@code isLast})也可能落在建连窗口里
     * (实测建连要 2s 量级), 而服务端只认末包(负序号)才吐最终识别文本 —— 补发时把标记丢了,
     * 这一轮就永远拿不到结果, 只能空转到看门狗。
     */
    private final Object pendingLock = new Object();
    private final List<PendingAudio> pendingAudioSegments = new ArrayList<>();
    private int pendingAudioBytes = 0;

    /**
     * 连接代次: 建连时递增, 旧连接的迟到回调据此丢弃 (见 {@link #isCurrentConnection(int)})
     */
    private final AtomicInteger connectGen = new AtomicInteger();

    /**
     * 暂存音频上限 (16k/16bit ≈ 32KB/s, 256KB ≈ 8s), 防连接迟迟不建立导致 OOM
     */
    private static final int MAX_PENDING_AUDIO_BYTES = 256 * 1024;

    public AudioStreamRecognition() {
        mWorkState = new StateResult<>(OP_STREAM_RECOGNITION, StateResult.STATE_IDLE, ErrorCode.ERR_NONE, null, null);
    }

    public boolean isWorking() {
        return mWorkState.getState() == StateResult.STATE_WORKING;
    }

    /* ---------------------------------------- *
     * 公开方法
     * ---------------------------------------- */

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    /**
     * 设置 模型版本
     *
     * @param resourceId 豆包流式语音识别模型2.0 推荐
     *                   小时版：volc.seedasr.sauc.duration
     *                   并发版：volc.seedasr.sauc.concurrent
     *                   豆包流式语音识别模型1.0
     *                   小时版：volc.bigasr.sauc.duration
     *                   并发版：volc.bigasr.sauc.concurrent
     */
    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    /**
     * 设置 WebSocket 地址
     *
     * @param wsUrl wss://openspeech.bytedance.com/api/v3/sauc/bigmodel（双向流式）
     *              wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async（双向流式优化版）
     *              wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream（流式输入）
     */
    public void setWsUrl(String wsUrl) {
        this.wsUrl = wsUrl;
    }

    /**
     * 开始流式识别，连接 WebSocket 并发送 init 配置
     *
     * @param param    音频和模型配置
     * @param callback 结果回调
     */
    public void start(@NonNull StreamRecognitionParam param,
                      @NonNull OnStreamRecognitionResultCallback callback) {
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
        mWorkState.setData(new Wrapper(param, callback));
        isUseStop = false;
        seq = 1;
        connected = false;
        // 开新一轮即作废上一轮连接的回调 (建连在本方法之后才真正开始, 见 connectAndInit)
        connectGen.incrementAndGet();
        synchronized (pendingLock) {
            pendingAudioSegments.clear();
            pendingAudioBytes = 0;
        }

        if (mWorkPool == null || mWorkPool.isShutdown()) {
            mWorkPool = Executors.newSingleThreadExecutor();
        }
        mWorkPool.submit(() -> connectAndInit(param));
    }

    /**
     * 发送音频数据
     *
     * @param audioData PCM/WAV 音频字节（16k 16bit mono raw）
     * @param isLast    是否为最后一个音频包
     * @return true = 已交给发送侧(已入队或已暂存, 终将送出); false = 这一包没有送出去
     *         (不在识别中 / 空包 / 建连期暂存溢出丢弃 / 线程池已关闭)。
     *         调用方(排查用的 asr_dump)据它决定要不要落盘 —— 落盘必须与真实上行一致,
     *         否则「落盘 = 送 ASR」这个前提不成立, 排查时会照着一段根本没上送的音频去判服务端。
     */
    public boolean sendAudio(@NonNull byte[] audioData, boolean isLast) {
        if (!isWorking()) {
            JL_Log.w(tag, "sendAudio", "Not working.");
            return false;
        }
        if (audioData.length == 0) {
            return false;
        }
        // 连接未建立(懒连接)期间先暂存, 连接就绪后补发, 避免开麦后首包音频丢失
        if (!connected) {
            synchronized (pendingLock) {
                if (pendingAudioBytes + audioData.length > MAX_PENDING_AUDIO_BYTES) {
                    JL_Log.w(tag, "sendAudio", "pending audio overflow("
                            + pendingAudioBytes + "), drop latest segment.");
                    return false;
                }
                pendingAudioBytes += audioData.length;
                pendingAudioSegments.add(new PendingAudio(audioData, isLast));
            }
            return true;
        }
        if (mWorkPool == null || mWorkPool.isShutdown()) {
            mWorkPool = Executors.newSingleThreadExecutor();
        }
        final boolean last = isLast;
        try {
            mWorkPool.submit(() -> sendAudioSegment(audioData, last));
        } catch (RejectedExecutionException e) {
            // 与 callbackStop 的 shutdownNow 撞上: 这一包确实没送出去, 不能对调用方报成功
            JL_Log.w(tag, "sendAudio", "submit failed: " + e);
            return false;
        }
        return true;
    }

    /**
     * 停止识别，发送结束标记并关闭连接
     */
    public void stop() {
        if (isWorking()) {
            isUseStop = true;
        }
        // 先作废在途连接的回调: 关掉 socket 后它的 onClosed/onFailure 还会回来, 那一刻的
        // callbackStop 守卫可能已被下一轮的 start() 复位 (见 isCurrentConnection)
        connectGen.incrementAndGet();
        connected = false;
        synchronized (pendingLock) {
            pendingAudioSegments.clear();
            pendingAudioBytes = 0;
        }
        if (mWebSocket != null) {
            try {
                mWebSocket.close(1000, "User stop");
            } catch (Exception ignored) {
            }
            mWebSocket = null;
        }
        callbackStop(getCallback(), ErrorCode.ERR_NONE, "User stops recognition.");
    }

    /* ---------------------------------------- *
     * WebSocket 连接与初始化
     * ---------------------------------------- */

    /**
     * 回调是否属于当前连接 (每次建连递增代次, 见 {@link #connectGen})
     * <p>
     * 旧连接的 onOpen/onMessage/onClosed 在 {@link #stop()}/{@link #callbackStop} 之后仍会到达。
     * 不校验就是「旧连接把新轮掐断」: callbackStop 里的 STATE_STOP 守卫已被新一轮的
     * {@link #start} 复位, 一次迟到的 onClosed 就会让新一轮立刻按「连接已关闭」收尾
     * (用户侧表现为这一轮突然结束、没有任何应答)。
     */
    private boolean isCurrentConnection(int gen) {
        return gen == connectGen.get();
    }

    private void connectAndInit(StreamRecognitionParam param) {
        try {
            final int gen = connectGen.incrementAndGet();
            String requestId = UUID.randomUUID().toString();
            String effectiveResource = TextUtils.isEmpty(resourceId)
                    ? "volc.bigasr.sauc.duration" : resourceId;

            Request request = new Request.Builder()
                    .url(wsUrl)
                    .header("X-Api-Key", apiKey)
                    .header("X-Api-Resource-Id", effectiveResource)
                    .header("X-Api-Request-Id", requestId)
                    .build();

            JL_Log.d(tag, "connectAndInit", "Connecting to " + wsUrl + " resource=" + effectiveResource);

            mWebSocket = httpClient.newWebSocket(request, new WebSocketListener() {
                @Override
                public void onOpen(@NonNull WebSocket webSocket, @NonNull Response response) {
                    if (!isCurrentConnection(gen)) return;
                    JL_Log.i(tag, "onOpen", "Connected, sending full client request.");
                    uiHandler.post(() -> {
                        OnStreamRecognitionResultCallback cb = getCallback();
                        if (cb != null) cb.onConnected();
                    });
                    // 连接成功后发送 init 配置, 再补发连接期间暂存的音频
                    if (mWorkPool == null || mWorkPool.isShutdown()) {
                        mWorkPool = Executors.newSingleThreadExecutor();
                    }
                    mWorkPool.submit(() -> {
                        if (!isCurrentConnection(gen)) return;
                        sendFullClientRequest(param);
                        connected = true;
                        flushPendingAudio();
                    });
                }

                @Override
                public void onMessage(@NonNull WebSocket webSocket, @NonNull ByteString bytes) {
                    if (!isCurrentConnection(gen)) return;
                    handleBinaryMessage(bytes.toByteArray());
                }

                @Override
                public void onMessage(@NonNull WebSocket webSocket, @NonNull String text) {
                    JL_Log.d(tag, "onMessage", "text: " + text);
                }

                @Override
                public void onClosed(@NonNull WebSocket webSocket, int code, @NonNull String reason) {
                    JL_Log.i(tag, "onClosed", "code=" + code + " reason=" + reason);
                    if (!isCurrentConnection(gen)) return;
                    connected = false;
                    callbackStop(getCallback(), ErrorCode.ERR_NONE, "Connection closed.");
                }

                @Override
                public void onFailure(@NonNull WebSocket webSocket, @NonNull Throwable t,
                                      @Nullable Response response) {
                    JL_Log.w(tag, "onFailure", "t=" + t.getMessage());
                    if (!isCurrentConnection(gen)) return;
                    connected = false;
                    callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "WebSocket failure: " + t.getMessage());
                }
            });
        } catch (Exception e) {
            JL_Log.w(tag, "connectAndInit", "Exception: " + e);
            callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Connect failed: " + e.getMessage());
        }
    }

    /* ---------------------------------------- *
     * 数据发送
     * ---------------------------------------- */

    /**
     * 发送 CLIENT_FULL_REQUEST（初始配置）
     */
    private void sendFullClientRequest(StreamRecognitionParam param) {
        try {
            String json = param.toString();
            byte[] payload = json.getBytes("UTF-8");
            byte[] compressed = gzipCompress(payload);
            byte[] packet = buildClientPacket(MSG_CLIENT_FULL_REQUEST, FLAG_POS_SEQUENCE, seq, compressed);
            seq++;

            JL_Log.d(tag, "sendFullClientRequest", "seq=" + (seq - 1) + " json=" + json);
            sendBytes(packet);
        } catch (Exception e) {
            JL_Log.w(tag, "sendFullClientRequest", "Exception: " + e);
            callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Send init failed: " + e.getMessage());
        }
    }

    /**
     * 连接建立并发送 init 配置后, 补发连接期间暂存的音频 (避免开麦后首包丢失)。
     */
    private void flushPendingAudio() {
        final List<PendingAudio> segments;
        synchronized (pendingLock) {
            if (pendingAudioSegments.isEmpty()) return;
            segments = new ArrayList<>(pendingAudioSegments);
            pendingAudioSegments.clear();
            pendingAudioBytes = 0;
        }
        JL_Log.d(tag, "flushPendingAudio", "flush " + segments.size() + " pending segments.");
        // 按暂存顺序补发, 末包标记原样带回去 —— 丢了它服务端不会吐最终识别文本
        for (PendingAudio seg : segments) {
            sendAudioSegment(seg.data, seg.isLast);
        }
    }

    /**
     * 发送 CLIENT_AUDIO_ONLY_REQUEST（音频数据）
     */
    private void sendAudioSegment(byte[] audioData, boolean isLast) {
        try {
            int flags = isLast ? FLAG_NEG_WITH_SEQUENCE : FLAG_POS_SEQUENCE;
            int packetSeq = isLast ? -seq : seq;
            byte[] compressed = gzipCompress(audioData);
            byte[] packet = buildClientPacket(MSG_CLIENT_AUDIO_ONLY, flags, packetSeq, compressed);

            JL_Log.d(tag, "sendAudioSegment", "seq=" + packetSeq + " size=" + audioData.length
                    + " compressed=" + compressed.length + " last=" + isLast);
            sendBytes(packet);

            if (!isLast) {
                seq++;
            }
        } catch (Exception e) {
            JL_Log.w(tag, "sendAudioSegment", "Exception: " + e);
            callbackError(getCallback(), ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Send audio failed: " + e.getMessage());
        }
    }

    private void sendBytes(byte[] data) {
        if (mWebSocket != null) {
            mWebSocket.send(ByteString.of(data));
        }
    }

    /* ---------------------------------------- *
     * 响应解析
     * ---------------------------------------- */

    private void handleBinaryMessage(byte[] data) {
        if (data == null || data.length < 4) {
            JL_Log.w(tag, "handleBinaryMessage", "Message too short: " + (data == null ? 0 : data.length));
            return;
        }

        try {
            int headerSize = data[0] & 0x0F;
            int messageType = (data[1] >> 4) & 0x0F;
            int flags = data[1] & 0x0F;
            int serialization = (data[2] >> 4) & 0x0F;
            int compression = data[2] & 0x0F;

            int offset = headerSize * 4;
            int payloadSeq = 0;
            boolean isLastPackage = false;

            // 解析 flags
            if ((flags & 0x01) != 0) {
                payloadSeq = ByteBuffer.wrap(data, offset, 4).getInt();
                offset += 4;
            }
            if ((flags & 0x02) != 0) {
                isLastPackage = true;
            }
            if ((flags & 0x04) != 0) {
                // 有 event 字段，跳过
                offset += 4;
            }

            // 根据消息类型解析
            int code = 0;
            int payloadSize = 0;
            if (messageType == MSG_SERVER_ERROR_RESPONSE) {
                code = ByteBuffer.wrap(data, offset, 4).getInt();
                payloadSize = ByteBuffer.wrap(data, offset + 4, 4).getInt();
                offset += 8;
            } else {
                // SERVER_FULL_RESPONSE
                payloadSize = ByteBuffer.wrap(data, offset, 4).getInt();
                offset += 4;
            }

            JL_Log.d(tag, "response", "type=" + messageType + " flags=" + flags
                    + " seq=" + payloadSeq + " size=" + payloadSize + " last=" + isLastPackage
                    + " code=" + code);

            if (messageType == MSG_SERVER_ERROR_RESPONSE && code != 0) {
                callbackError(getCallback(), ErrorCode.SUB_ERR_OP_FAILED,
                        "Server error code: " + code);
                return;
            }

            // 读取 payload
            if (payloadSize > 0 && offset + payloadSize <= data.length) {
                byte[] payload = new byte[payloadSize];
                System.arraycopy(data, offset, payload, 0, payloadSize);

                // 解压
                if (compression == 0x01) {
                    payload = gzipDecompress(payload);
                }

                // 解析 JSON
                if (serialization == 0x01 && payload != null) {
                    String json = new String(payload, "UTF-8");
                    JL_Log.d(tag, "response", "json=" + json);
                    parseResultJson(json, isLastPackage, payloadSeq);
                }
            }
        } catch (Exception e) {
            JL_Log.w(tag, "handleBinaryMessage", "Parse error: " + e);
        }
    }

    /**
     * 解析服务端返回的识别结果 JSON
     * <p>
     * 兼容两种返回格式：
     * - 1.0 (bigasr):    {"result":[{"text":"识别文本"}]}
     * - 2.0 (bigmodel):  {"result":{"additions":{"text":"识别文本","utterances":[...]}}}
     * <p>
     * 2.0 里累计文本在 {@code result.additions.text}（对象），不再是 1.0 的数组结构；
     * 若只按数组解析会永远拿到空串，导致「服务端有识别文本但 App 不返回」。
     */
    private void parseResultJson(String json, boolean isLastPackage, int sequence) {
        if (TextUtils.isEmpty(json)) return;

        try {
            JsonObject root = gson.fromJson(json, JsonObject.class);
            if (root == null) return;

            // 提取累计识别文本
            String text = extractText(root);

            JL_Log.d(tag, "parseResultJson", "text=" + text + " final=" + isLastPackage);

            final String finalText = text;
            uiHandler.post(() -> {
                OnStreamRecognitionResultCallback cb = getCallback();
                if (cb != null) {
                    cb.onRecognitionResult(finalText, isLastPackage, sequence, json);
                }
            });

            if (isLastPackage) {
                uiHandler.post(() -> callbackStop(getCallback(), ErrorCode.ERR_NONE, "Stream recognition completed."));
            }
        } catch (JsonSyntaxException e) {
            JL_Log.w(tag, "parseResultJson", "JSON parse error: " + e);
        }
    }

    /**
     * 从识别结果 JSON 提取累计识别文本。
     * <p>
     * 兼容 1.0（result 为数组，text 在 result[0].text）与
     * 2.0（result 为对象，text 在 result.additions.text）两种结构。
     */
    private static String extractText(JsonObject root) {
        if (root == null || !root.has("result")) return "";
        JsonElement result = root.get("result");
        if (result.isJsonArray()) {
            // 1.0 结构: result[0].text
            JsonArray array = result.getAsJsonArray();
            if (array.size() == 0) return "";
            JsonElement first = array.get(0);
            if (first.isJsonObject() && first.getAsJsonObject().has("text")) {
                return first.getAsJsonObject().get("text").getAsString();
            }
            return "";
        }
        if (result.isJsonObject()) {
            // 2.0 结构: result.additions.text (或 result.text 直接)
            JsonObject obj = result.getAsJsonObject();
            if (obj.has("additions") && obj.get("additions").isJsonObject()) {
                JsonObject additions = obj.getAsJsonObject("additions");
                if (additions.has("text")) {
                    return additions.get("text").getAsString();
                }
            }
            if (obj.has("text")) {
                return obj.get("text").getAsString();
            }
        }
        return "";
    }

    /* ---------------------------------------- *
     * 二进制协议工具
     * ---------------------------------------- */

    /**
     * 构建客户端请求包
     * <p>
     * 格式：header(4B) + seq(4B BE) + payload_size(4B BE) + payload
     */
    private static byte[] buildClientPacket(int messageType, int flags, int seq, byte[] payload) {
        byte header1 = (byte) ((messageType << 4) | flags);
        byte[] header = {HEADER_BYTE_0, header1, HEADER_BYTE_2, HEADER_BYTE_3};

        ByteBuffer buffer = ByteBuffer.allocate(4 + 4 + 4 + payload.length);
        buffer.put(header);                    // 4 bytes header
        buffer.putInt(seq);                    // 4 bytes sequence (big-endian)
        buffer.putInt(payload.length);         // 4 bytes payload size
        buffer.put(payload);                   // payload
        return buffer.array();
    }

    /* ---------------------------------------- *
     * 压缩 / 解压工具
     * ---------------------------------------- */

    private static byte[] gzipCompress(byte[] data) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bos)) {
            gzip.write(data);
        }
        return bos.toByteArray();
    }

    @Nullable
    private static byte[] gzipDecompress(byte[] data) {
        try (ByteArrayInputStream bis = new ByteArrayInputStream(data);
             GZIPInputStream gzip = new GZIPInputStream(bis);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = gzip.read(buf)) != -1) {
                bos.write(buf, 0, len);
            }
            return bos.toByteArray();
        } catch (IOException e) {
            JL_Log.w("AudioStreamRecognition", "gzipDecompress", "error: " + e);
            return null;
        }
    }

    /* ---------------------------------------- *
     * 回调管理
     * ---------------------------------------- */

    @Nullable
    private OnStreamRecognitionResultCallback getCallback() {
        Wrapper wrapper = mWorkState.getData();
        return wrapper != null ? wrapper.getCallback() : null;
    }

    private void callbackError(@Nullable OnStreamRecognitionResultCallback callback,
                               int code, String message) {
        if (callback == null) return;
        if (mWorkState.getState() != StateResult.STATE_WORKING) return;
        JL_Log.w(tag, "callbackError", "code=" + code + " msg=" + message);
        uiHandler.post(() -> {
            OnStreamRecognitionResultCallback cb = getCallback();
            if (cb != null) cb.onError(code, message);
        });
        callbackStop(callback, code, message);
    }

    private void callbackStop(@Nullable OnStreamRecognitionResultCallback callback,
                              int code, String message) {
        if (mWorkState.getState() == StateResult.STATE_STOP) return;
        // 本轮到此为止: 作废它的连接回调, 免得旧的 onClosed/onFailure 又来收尾一次
        connectGen.incrementAndGet();

        if (isUseStop) {
            code = ErrorCode.ERR_NONE;
            message = "User stops recognition.";
            isUseStop = false;
        }
        JL_Log.i(tag, "callbackStop", "code=" + code + " msg=" + message);
        mWorkState.setState(StateResult.STATE_STOP);
        mWorkState.setCode(code);
        mWorkState.setMessage(message);

        if (mWebSocket != null) {
            try {
                mWebSocket.close(1000, message);
            } catch (Exception ignored) {
            }
            mWebSocket = null;
        }
        connected = false;
        if (mWorkPool != null && !mWorkPool.isShutdown()) {
            mWorkPool.shutdownNow();
            mWorkPool = null;
        }

        if (callback != null) {
            callback.onStop(code, message);
        }
    }

    /* ---------------------------------------- *
     * 内部包装类
     * ---------------------------------------- */

    private static class Wrapper {
        @NonNull
        private final StreamRecognitionParam param;
        @NonNull
        private final OnStreamRecognitionResultCallback callback;

        Wrapper(@NonNull StreamRecognitionParam param,
                @NonNull OnStreamRecognitionResultCallback callback) {
            this.param = param;
            this.callback = callback;
        }

        @NonNull
        public OnStreamRecognitionResultCallback getCallback() {
            return callback;
        }
    }

    /**
     * 暂存的一段音频
     * <p>
     * 必须连同 {@link #isLast} 一起存: 末包决定了服务端何时吐最终识别文本, 补发时丢弃标记
     * 等于这一轮永远收不到结果 (见 {@link #pendingAudioSegments})。
     */
    private static class PendingAudio {
        private final byte[] data;
        private final boolean isLast;

        PendingAudio(byte[] data, boolean isLast) {
            this.data = data;
            this.isLast = isLast;
        }
    }
}
