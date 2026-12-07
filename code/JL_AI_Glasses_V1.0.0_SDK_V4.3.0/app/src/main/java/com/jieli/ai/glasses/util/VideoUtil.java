/**
 * Des:
 * author: Bob
 * date: 2026/05/19
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.util;

import android.media.MediaMetadataRetriever;
import android.text.TextUtils;

import com.jieli.bluetooth.utils.JL_Log;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.text.MessageFormat;

public class VideoUtil {
    static String tag = "VideoUtil";


    /**
     * 获取本地视频的时长
     *
     * @param videoPath 本地视频路径
     * @return 视频时长，单位为秒
     */
    public static int retrieveLocalVideoDuration(String videoPath) {
        int duration = 0;
        MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();

        try {
            mediaMetadataRetriever.setDataSource(videoPath);
        } catch (Exception e) {
            e.printStackTrace();
        }

        try {
            String durationStr = mediaMetadataRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!TextUtils.isEmpty(durationStr) && TextUtils.isDigitsOnly(durationStr)) {
                duration = Integer.parseInt(durationStr) / 1000;//cast to second
            }
        } catch (NumberFormatException e) {
            e.printStackTrace();
        } finally {
            try {
                mediaMetadataRetriever.release();
            } catch (IOException e) {
//                throw new RuntimeException(e);
                JL_Log.e(tag, "retrieveLocalVideoDuration", "RuntimeException: " + e.getMessage());
            }
        }

        if (duration <= 0) {
            duration = retrieveAviDuration(videoPath);
        }
//        JLog.i(tag, "videoPath=" + videoPath + ", duration=" + duration);
        return duration;
    }

    /**
     * 获取专用的AVI视频文件的时长
     *
     * @param inPath 本地视频路径
     * @return 视频文件的时长
     */
    private static int retrieveAviDuration(String inPath) {
        FileInputStream fileInputStream = null;
        byte[] data = new byte[1024]; //1KB
        byte[] headData = new byte[300 * 1024]; //300KB
        int currentSize = 0;
        int dataLength = 0;
        byte[] secPerFrame = new byte[4];
        byte[] allFrameCount = new byte[4];
        long totalFrames;
        long microSecPerFrame;
        long duration = 0;

        try {
            fileInputStream = new FileInputStream(inPath);
        } catch (FileNotFoundException e) {
            e.printStackTrace();
        }

        if (fileInputStream == null) {
            return 0;
        }

        while (true) {
            try {
                if ((dataLength = fileInputStream.read(data)) == -1) break;
            } catch (IOException e) {
                e.printStackTrace();
            }

            if ((currentSize + dataLength) <= headData.length) {
                System.arraycopy(data, 0, headData, currentSize, dataLength);
            }

            currentSize += dataLength;
            if (currentSize < (headData.length - 1024)) {
                if (currentSize >= (30 * 1024)) {
                    System.arraycopy(headData, 32, secPerFrame, 0, 4);    // rate
                    System.arraycopy(headData, 48, allFrameCount, 0, 4);  // frame Count

                    totalFrames = getLong(allFrameCount);
                    microSecPerFrame = getLong(secPerFrame);
                    if (microSecPerFrame > 0) {
                        duration = (long) Math.floor(totalFrames / (1000000.0f / microSecPerFrame));
                    }
                    break;
                }
            }
        }
        try {
            fileInputStream.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        return (int) duration;
    }

    /* byte[] -> long */
    private static long getLong(byte[] buf) {
        if (buf == null) {
            throw new IllegalArgumentException("byte array is null!");
        }
        if (buf.length > 8) {
            throw new IllegalArgumentException("byte array size > 8 !");
        }
        long r = 0;
        for (int i = buf.length - 1; i >= 0; i--) {
            r <<= 8;
            r |= (buf[i] & 0x00000000000000ff);
        }
        return r;
    }

    /**
     * 把时长转换成能让人看懂的格式
     * @param time 时间长度，单位为秒
     * @return 转换后的时间格式
     */
    public static String formatDuration(int time) {
        int hour = time / 60 / 60 % 24;
        int min = time / 60 % 60;
        int sec = time % 60;
        if (hour == 0) {
            return MessageFormat.format("{0,number,00}:{1,number,00}", min, sec);
        } else {
            return MessageFormat.format("{0,number,00}:{1,number,00}:{2,number,00}", hour, min, sec);
        }
    }

    /**
     * 把时长转换成能让人看懂的格式
     * @param timeMs 时间长度，单位为毫秒
     * @return 转换后的时间格式
     */
    public static String formatDurationMS(int timeMs) {
        int totalSeconds = timeMs / 1000;

        int seconds = totalSeconds % 60;
        int minutes = (totalSeconds / 60) % 60;
        int hours   = totalSeconds / 3600;

        if (hours > 0) {
            return MessageFormat.format("{0,number,00}:{1,number,00}:{2,number,00}", hours, minutes, seconds);
        } else {
            return MessageFormat.format("{0,number,00}:{1,number,00}", minutes, seconds);
        }
    }
}
