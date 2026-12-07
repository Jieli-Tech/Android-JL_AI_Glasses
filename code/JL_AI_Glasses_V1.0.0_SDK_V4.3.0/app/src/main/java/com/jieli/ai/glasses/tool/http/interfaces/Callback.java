package com.jieli.ai.glasses.tool.http.interfaces;

import com.jieli.ai.glasses.tool.http.model.Error;

/**
 * @ClassName: Callback
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/2/15 11:29
 */
public interface Callback<T> {
    void onResult(T result);

    void onError(Error error);
}
