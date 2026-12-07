package com.jieli.ai.glasses.tool.device

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.data.local.repository.ChatRepository
import com.jieli.ai.glasses.data.local.repository.MediaCacheRepository
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.http.FavoriteFileManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * DeviceDataCleaner
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/24
 * note: 设备本地数据清理
 *
 * 设备从配对历史中被移除 (解除配对 / 恢复出厂设置) 后, 它的对话记录、翻译记录、媒体文件与设备设置
 * 都成了再也访问不到的孤儿 —— 由本类统一收拾。触发点在 `GlassesViewModel.onHistoryBluetoothDeviceChange`。
 */
object DeviceDataCleaner {

    private const val TAG = "DeviceDataCleaner"

    /**
     * 设备数据已清理完
     *
     * 清理删的是整个 `<uuid>/<mac>` 目录，而相册页手里只有内存里那份分页结果——不重读的话，
     * 被删文件会以「点开一片空白」的死路径形式继续留在界面上（详见相册页的观察者）。
     * 事件在删完目录之后才发，观察者拿到时磁盘已经是最新状态。
     */
    private val _deviceDataClearedMLD = MutableLiveData<Unit>()
    val deviceDataClearedMLD: LiveData<Unit> = _deviceDataClearedMLD

    /**
     * 删目录是磁盘 I/O (一个设备目录下可能有成百上千个图片/音频), 不能压在主线程上
     */
    private val service: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * 清除一台设备的全部本地数据 (库记录 + 设备目录 + 设备设置)
     *
     * 地址取 [DeviceUtil.getHistoryDeviceAddresses] 的全部别名 —— 落库的 mac 可能是其中任意一个。
     * 库删除是异步的 (各自串行线程), 文件与设置同样不阻塞调用方 (回调在主线程)。
     *
     * @param context 上下文; 为空时不处理
     * @param history 被移除的历史记录
     */
    fun clearDeviceData(context: Context?, history: HistoryBluetoothDevice) {
        if (null == context) return
        val macs = DeviceUtil.getHistoryDeviceAddresses(history)
        if (macs.isEmpty()) return
        JL_Log.d(TAG, "clearDeviceData", "macs : $macs, device : ${history.name}")
        ChatRepository.getInstance().removeDeviceData(macs)
        TranslationRepository.getInstance().removeDeviceData(macs)
        MediaCacheRepository.getInstance().removeDeviceData(macs)
        for (mac in macs) {
            ConfigKit.getInstance().removeDeviceSettings(mac)
        }
        //设备没了，UsbManager 里缓存的待同步列表、U 盘句柄与相册目录都是它的，一起丢掉；
        //清单文件本身在设备目录里，会随下面的删目录一起清掉
        if (UsbManager.isInit()) {
            UsbManager.getInstance(context).resetForDeviceChange()
        }
        service.execute {
            //设备的收藏也要一起清：收藏按 uuid + mac 分键存着，文件删了键还在的话，重新配对同一台
            //设备会把一堆点不开的死路径捡回来（「收藏」Tab 会空着还一直显示）
            val removed = FavoriteFileManager.getInstance().removeFavoritesOfDevices(macs)
            if (removed > 0) {
                JL_Log.i(TAG, "clearDeviceData", "remove $removed favorite keys of $macs")
            }
            for (mac in macs) {
                FileUtil.deleteDeviceFolder(context, mac)
            }
            _deviceDataClearedMLD.postValue(Unit)
        }
    }
}
