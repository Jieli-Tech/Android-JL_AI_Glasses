package com.jieli.ai.glasses.tool.view;

/**
 * @ClassName: ActivityManager
 * @Description: java类作用描述
 * @Author: ZhangHuanMing
 * @CreateDate: 2025/4/21 20:51
 */


import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import androidx.annotation.NonNull;

import com.jieli.bluetooth.utils.JL_Log;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Stack;

public class ActivityManager {
    @SuppressLint({"StaticFieldLeak"})
    private static ActivityManager mInstance;
    private static boolean isInit = false;
    private Stack<Activity> activityStack;
    private final String TAG = "ActivityLifecycle";
    private Activity currentActivity;
    private final Application.ActivityLifecycleCallbacks callbacks = new Application.ActivityLifecycleCallbacks() {
        public void onActivityCreated(@NonNull Activity activity, Bundle savedInstanceState) {
            ActivityManager.this.pushActivity(activity);
            JL_Log.i(TAG, "onActivityCreated:" + activity.getClass().getName());
        }

        public void onActivityStarted(@NonNull Activity activity) {
        }

        public void onActivityResumed(@NonNull Activity activity) {
            ActivityManager.this.currentActivity = activity;
            JL_Log.i(TAG, "onActivityResumed:" + activity.getClass().getName());
        }

        public void onActivityPaused(@NonNull Activity activity) {
        }

        public void onActivityStopped(@NonNull Activity activity) {
        }

        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
        }

        public void onActivityDestroyed(Activity activity) {
            JL_Log.i(TAG, "onActivityDestroyed:" + activity.getClass().getName());
            ActivityManager.this.popActivity(activity);
            if (ActivityManager.this.activityStack.isEmpty()) {
                ActivityManager.this.currentActivity = null;
            }

        }
    };

    public static ActivityManager getInstance() {
        if (!isInit) {
            throw new RuntimeException("ActivityManager没有初始化...");
        } else {
            return mInstance;
        }
    }

    public static void init(Application application) {
        isInit = true;
        mInstance = new ActivityManager();
        mInstance.registerActivityLifecycleCallbacks(application);
    }

    private void registerActivityLifecycleCallbacks(Application application) {
        application.registerActivityLifecycleCallbacks(this.callbacks);
    }

    private ActivityManager() {
    }

    public Activity getCurrentActivity() {
        return this.currentActivity;
    }

    private void pushActivity(Activity activity) {
        if (this.activityStack == null) {
            this.activityStack = new Stack<>();
        }
        this.activityStack.add(activity);
    }

    public void popActivity(Activity activity) {
        if (this.activityStack != null && activity != null) {
            this.activityStack.remove(activity);
        }

    }

    public Activity peekActivity() {
        return this.activityStack.peek();
    }

    public Activity getTopActivity() {
        return this.activityStack != null && !this.activityStack.isEmpty() ? this.activityStack.lastElement() : null;
    }

    public void popAllActivity() {
        if (this.activityStack != null) {
            for (Activity activity : this.activityStack) {
                if (activity != null) {
                    JL_Log.d(TAG, "popAllActivity", "finish " + activity.getClass().getName());
                    activity.finish();
                }
            }

        }
    }

    /**
     * 退出应用：结束所有 Activity 并终止进程
     *
     * <p>
     * 供「用户主动退出」类入口调用（如强制升级时用户确认放弃更新）。之所以不挂在 MainActivity 上：
     * 触发点可能在盖在它上面的子页面（如「关于」页），而 MainActivity.onDestroy 里那条退出闸门只认
     * 「用户双击返回」这个私有标记，子页面置不了位 —— 那时单独 finish 只会把界面关掉，App 还在后台活着。
     * </p>
     */
    public void exitApp() {
        JL_Log.i(TAG, "exitApp", "exit app by user request.");
        popAllActivity();
        System.exit(0);
    }

    /**
     * 结束除指定类型之外的所有 Activity（用于把界面收敛到某一个页面）
     *
     * <p>
     * 只做 {@link Activity#finish()}，不会终止进程。遍历的是栈快照，
     * 避免 finish 触发的生命周期回调在遍历过程中修改栈。
     * </p>
     *
     * @param keepClass 需要保留的 Activity 类型
     */
    public void finishOthers(@NonNull Class<?> keepClass) {
        if (this.activityStack == null || this.activityStack.isEmpty()) {
            return;
        }
        List<Activity> snapshot = new ArrayList<>(this.activityStack);
        for (Activity activity : snapshot) {
            if (activity != null && !keepClass.isInstance(activity) && !activity.isFinishing()) {
                JL_Log.i(TAG, "finishOthers", "finish " + activity.getClass().getName());
                activity.finish();
            }
        }
    }

    public Activity findActivityByName(String name) {
        Iterator<Activity> var2 = this.activityStack.iterator();
        Activity activity;
        do {
            if (!var2.hasNext()) {
                return null;
            }

            activity = var2.next();
        } while (!activity.getClass().getName().equals(name));

        return activity;
    }

    public int getCacheActivitySize() {
        return this.activityStack == null ? 0 : this.activityStack.size();
    }
}

