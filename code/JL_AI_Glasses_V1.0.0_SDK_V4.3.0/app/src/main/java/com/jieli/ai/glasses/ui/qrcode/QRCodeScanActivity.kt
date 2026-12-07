package com.jieli.ai.glasses.ui.qrcode

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.os.SystemClock
import android.provider.MediaStore
import android.view.View
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.databinding.ActivityQrcodeScanBinding
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.ai.glasses.util.enableEdgeToEdgeDark
import com.jieli.bluetooth.utils.JL_Log
import com.king.camera.scan.AnalyzeResult
import com.king.camera.scan.CameraScan
import com.king.camera.scan.analyze.Analyzer
import com.king.camera.scan.util.PointUtils
import com.king.wechat.qrcode.WeChatQRCodeDetector
import com.king.wechat.qrcode.scanning.WeChatCameraScanActivity
import com.king.wechat.qrcode.scanning.analyze.WeChatScanningAnalyzer
import org.opencv.core.Mat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * QRCodeScanActivity
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 扫码界面
 * @since 2025/9/8
 */
open class QRCodeScanActivity : WeChatCameraScanActivity() {

    companion object {

        /**
         * 每 N 帧记一次相机帧信息
         *
         * 30 帧大约每秒一条：足够证明相机在出帧，又不会把日志文件刷爆。
         */
        private const val FRAME_LOG_INTERVAL = 30
    }

    private val TAG: String = javaClass.getSimpleName()

    private lateinit var binding: ActivityQrcodeScanBinding
    private val threadPool: ExecutorService = Executors.newSingleThreadExecutor()

    private val selectImageLauncher: ActivityResultLauncher<Intent?> =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result: ActivityResult? ->
            if (result != null && result.resultCode == RESULT_OK) {
                parsePhoto(result.data)
            }
        }

    override fun initUI() {
        enableEdgeToEdgeDark()
        binding = ActivityQrcodeScanBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(
            binding.main
        ) { v: View, insets: WindowInsetsCompat ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, 0, systemBars.right, systemBars.bottom)
            insets
        }
        super.initUI()
        initTopBar()
        binding.btnFlashlight.setOnClickListener {
            toggleTorchState()
            updateLightUI(this.isLightOn)
        }
        binding.btnSelectFromAlbum.setOnClickListener {
            tryToSelectPhoto()
        }
        updateLightUI(this.isLightOn)
    }

    override fun initCameraScan(cameraScan: CameraScan<MutableList<String?>?>) {
        super.initCameraScan(cameraScan)
        cameraScan.setPlayBeep(true)
    }

    override fun createAnalyzer(): Analyzer<MutableList<String?>?>? {
        // 如果需要返回结果二维码位置信息，则初始化分析器时，isOutputVertices参数传 true 即可
        @Suppress("UNCHECKED_CAST")
        val delegate = WeChatScanningAnalyzer(true) as Analyzer<MutableList<String?>?>
        return object : Analyzer<MutableList<String?>?> {

            private val frameIndex = AtomicInteger()

            override fun analyze(
                image: ImageProxy,
                listener: Analyzer.OnAnalyzeListener<MutableList<String?>?>
            ) {
                val index = frameIndex.incrementAndGet()
                val start = SystemClock.elapsedRealtime()
                // 「扫不出」没有任何现成日志，只能靠这两条区分：相机没出帧（一条都没有）与
                // 出了帧但检测器没结果（有帧日志、result=0）。相册选图走同一套检测器，
                // 两边一对比就能判断问题在相机链路还是检测器本身
                if (index == 1 || index % FRAME_LOG_INTERVAL == 0) {
                    JL_Log.i(
                        TAG, "analyze",
                        "frame=$index, size=${image.width}x${image.height}, " +
                                "format=${image.format}, rotation=${image.imageInfo.rotationDegrees}"
                    )
                }
                delegate.analyze(image, object :
                    Analyzer.OnAnalyzeListener<MutableList<String?>?> {

                    override fun onSuccess(result: AnalyzeResult<MutableList<String?>?>) {
                        JL_Log.i(
                            TAG, "analyze",
                            "frame=$index, result=${result.result?.size ?: 0}, " +
                                    "cost=${SystemClock.elapsedRealtime() - start}ms"
                        )
                        listener.onSuccess(result)
                    }

                    override fun onFailure(e: Exception?) {
                        JL_Log.w(
                            TAG, "analyze",
                            "frame=$index, failure=${e?.message}, " +
                                    "cost=${SystemClock.elapsedRealtime() - start}ms"
                        )
                        listener.onFailure(e)
                    }
                })
            }
        }
    }

    override fun startCamera() {
        JL_Log.i(TAG, "startCamera", "request camera")
        super.startCamera()
    }

    override fun isContentView(): Boolean {
        return false
    }

    override fun getLayoutId(): Int {
        return R.layout.activity_qrcode_scan
    }

    override fun getFlashlightId(): Int {
        return View.NO_ID
    }

    override fun onScanResultCallback(result: AnalyzeResult<MutableList<String?>?>) {
        //停止分析
        cameraScan.setAnalyzeImage(false)

        // 显示结果点
        displayResultPoint(result)

        handleResult(result.getResult()[0])
    }

    private val isLightOn: Boolean
        get() = cameraScan.isTorchEnabled

    protected fun showTips(resId: Int) {
        showTips(getString(resId))
    }

    protected fun showTips(content: String) {
        JL_Log.d(TAG, "showTips", content)
        ToastUtil.showTips(this, content)
    }

    private fun initTopBar() {
        binding.viewTopBar.btnLeft.setCompoundDrawablesRelativeWithIntrinsicBounds(
            R.drawable.ic_back_white,
            0,
            0,
            0
        )
        binding.viewTopBar.btnLeft.setOnClickListener{ finish() }
        binding.viewTopBar.tvTitle.text = getString(R.string.scan_qr_code)
        binding.viewTopBar.tvTitle.setTextColor(ContextCompat.getColor(this, R.color.white))
    }

    private fun updateLightUI(isOn: Boolean) {
        binding.btnFlashlight.setImageResource(if (isOn) R.drawable.ic_flashlight_black else R.drawable.ic_flashlight_white)
    }

    private fun asyncThread(runnable: Runnable) {
        if (threadPool.isShutdown) return
        threadPool.execute(runnable)
    }

    private fun displayResultPoint(result: AnalyzeResult<MutableList<String?>?>?) {
        val list: MutableList<Point?> = ArrayList()
        if (result is WeChatScanningAnalyzer.QRCodeAnalyzeResult<*>) {
            val analyzeResult: WeChatScanningAnalyzer.QRCodeAnalyzeResult<*> =
                result as WeChatScanningAnalyzer.QRCodeAnalyzeResult<*>
            val width: Int = result.getImageWidth()
            val height: Int = result.getImageHeight()

            val mats: MutableList<Mat>? = analyzeResult.points
            if (mats != null) {
                for (mat in mats) {
                    val point0 = Point(mat.get(0, 0)[0].toInt(), mat.get(0, 1)[0].toInt())
                    val point1 = Point(mat.get(1, 0)[0].toInt(), mat.get(1, 1)[0].toInt())
                    val point2 = Point(mat.get(2, 0)[0].toInt(), mat.get(2, 1)[0].toInt())
                    val point3 = Point(mat.get(3, 0)[0].toInt(), mat.get(3, 1)[0].toInt())

                    val centerX = (point0.x + point1.x + point2.x + point3.x) / 4
                    val centerY = (point0.y + point1.y + point2.y + point3.y) / 4

                    //将实际的结果中心点坐标转换成界面预览的坐标
                    val point: Point = PointUtils.transform(
                        centerX, centerY, width, height,
                        viewfinderView.width, viewfinderView.height
                    )
                    list.add(point)
                }
            }
        }
        //显示结果点信息
        viewfinderView.showResultPoints(list)
    }

    private fun tryToSelectPhoto() {
        //系统相册选择器返回的 Uri 自带临时读授权，解析它不需要 READ_EXTERNAL_STORAGE /
        //READ_MEDIA_IMAGES；先申请权限的话，用户拒绝后反而用不了「从相册选图」
        selectImageLauncher.launch(
            Intent(
                Intent.ACTION_PICK,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            )
        )
    }

    @Suppress("DEPRECATION")
    private fun parsePhoto(data: Intent?) {
        if (null == data) return
        try {
            val bitmap: Bitmap? =
                MediaStore.Images.Media.getBitmap(contentResolver, data.data)
            if (null != bitmap) {
                asyncThread {
                    val result: MutableList<String?> = WeChatQRCodeDetector.detectAndDecode(bitmap)
                    runOnUiThread {
                        val text = if (result.isEmpty()) "" else result.get(0)
                        handleResult(text)
                    }
                }
                return
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        showTips(getString(R.string.scan_code_tips))
    }

    private fun handleResult(text: String?) {
        JL_Log.d(TAG, "handleResult", text)
        val intent = Intent()
        intent.putExtra(CameraScan.SCAN_RESULT, text)
        setResult(RESULT_OK, intent)
        finish()
    }
}