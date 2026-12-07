/**
 * Des:
 * author: Bob
 * date: 2026/05/16
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */
package com.jieli.ai.glasses.ui

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.navigation.NavigationBarView
import com.google.gson.Gson
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.local.repository.ChatRepository
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.databinding.ActivityMainBinding
import com.jieli.ai.glasses.service.ForegroundService
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.record.AIRecordManager
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.tool.view.ActivityManager
import com.jieli.ai.glasses.ui.ai.AIFunctionsFragment
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.ui.base.BaseFragment
import com.jieli.ai.glasses.ui.dialog.AppUpdateCheckDialog
import com.jieli.ai.glasses.ui.gallery.GalleryFragment
import com.jieli.ai.glasses.ui.glasses.GlassesFragment
import com.jieli.ai.glasses.ui.home.ViewPagerAdapter
import com.jieli.ai.glasses.ui.mine.MineFragment
import com.jieli.ai.glasses.ui.viewmodel.AppUpdateViewModel
import com.jieli.ai.glasses.ui.widget.EditTabView
import com.jieli.ai.glasses.ui.widget.dialog.TipsDialog
import com.jieli.ai.glasses.util.PermissionUtil
import com.jieli.ai.glasses.util.ViewUtil
import com.jieli.ai.glasses.util.enableEdgeToEdgeLight
import com.jieli.bluetooth.utils.JL_Log
import permissions.dispatcher.NeedsPermission
import permissions.dispatcher.OnPermissionDenied
import permissions.dispatcher.OnShowRationale
import permissions.dispatcher.PermissionRequest
import permissions.dispatcher.RuntimePermissions
import kotlin.system.exitProcess

@RuntimePermissions
class MainActivity : BaseActivity() {

    companion object {
        private const val TAB_GLASSES = 0
        private const val TAB_AI = 1
        private const val TAB_GALLERY = 2
        private const val TAB_MINE = 3
    }

    private lateinit var binding: ActivityMainBinding

    /**
     * 各 Tab 页的构造方式，下标与 TAB_* 常量一一对应。
     *
     * 只存「怎么造」，不存造出来的实例：实例由 ViewPagerAdapter 按需创建，界面上真正在跑的那个
     * 得回 FragmentManager 里找（见 [galleryFragment]）。
     */
    private val fragmentCreators: List<() -> BaseFragment> = listOf(
        { GlassesFragment.newInstance() },
        { AIFunctionsFragment.newInstance() },
        { GalleryFragment.newInstance() },
        { MineFragment.newInstance() },
    )

    private lateinit var appUpdateViewModel: AppUpdateViewModel

    /**
     * 设备模式协调：OTG 跳转相册、相册页进出时的模式切换
     */
    private lateinit var mainViewModel: MainViewModel

    /**
     * 当前所在的底部 Tab 下标
     */
    private var lastTabIndex = TAB_GLASSES

    /**
     * 是否有一笔待处理的「跳转相册页」请求（MainActivity 不在前台时延后到 onResume 处理）
     */
    private var pendingGotoGallery = false

    /**
     * 用户主动退出(双击返回)
     *
     * 只有这条显式路径才允许在销毁时结束进程。用 isFinishing 判断太宽：任何一次 finish()
     * 都会把整个进程无声杀掉，用户看到的就是 App 毫无过渡地消失，日志里还查不到原因。
     */
    private var isUserExit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdgeLight()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setWindowStatus()

        //账号登录成功，即可认为隐私政策已同意
        GlassesApplication.application.initSDK()
        appUpdateViewModel = ViewModelProvider(this)[AppUpdateViewModel::class.java]
        mainViewModel = ViewModelProvider(this)[MainViewModel::class.java]
        initUI()
        observeUpdateState()
        observeDeviceMode()
        tryToStartForegroundService()
        // 上次进程被系统杀掉时，会话走不到收尾，库里会留下「只有提问没有应答」的半截轮次。
        // 只在启动这一刻清一次：之后由会话收尾负责(见 ChatRepository.finishChatSession)，
        // 用户自己删记录后不再清 —— 否则删掉一条应答会连带把对应的提问也删掉
        ChatRepository.getInstance().cleanupStaleRecords()
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    @NeedsPermission(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun onPostNotificationPermissionGrant() {
        dismissPermissionTipsDialog()
        startForegroundService()
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    @OnShowRationale(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun onPostNotificationPermissionShowRationale(request: PermissionRequest?) {
        request?.proceed()
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    @OnPermissionDenied(value = [Manifest.permission.POST_NOTIFICATIONS])
    fun onPostNotificationPermissionDenied() {
        dismissPermissionTipsDialog()
    }


    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    @SuppressLint("GestureBackNavigation", "MissingSuperCall")
    override fun onBackPressed() {
        if (onBackPressedIntercept?.invoke() == true) {
            return
        }
        if (ViewUtil.checkMultiClick(2, 1000L) == 0) {
            isUserExit = true
            finish()
        } else {
            showTips(getString(R.string.tips_exit_app))
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingGotoGallery) {
            //后台期间收到过跳转请求：此时才真正切 Tab
            pendingGotoGallery = false
            switchToGalleryTab()
            return
        }
        //回到前台时若停留在相册页，重新对齐一次设备模式。
        //onGalleryTabEntered 内部幂等（已处于 PC 从机模式会直接返回），不会重复发命令。
        if (binding.vp2Container.currentItem == TAB_GALLERY) {
            mainViewModel.onGalleryTabEntered()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        //「App 莫名消失」的归因线索: 这几个值能区分「用户退出 / 登录态失效 / 系统收栈」
        JL_Log.i(
            TAG, "onDestroy",
            "isUserExit : $isUserExit, isExitLogin : ${GlassesApplication.application.isExitLogin()}, " +
                    "isFinishing : $isFinishing, isChangingConfigurations : $isChangingConfigurations"
        )
        // 只有真的走到了「退出」才杀进程。
        // 原来的无条件 exitProcess 会把「MainActivity 因任何原因销毁」都变成整个进程被杀 ——
        // 连内存回收导致的销毁、系统移除 task 都算，用户看到的就是 App 毫无过渡地消失。
        // 上一版收敛到 isFinishing 仍然偏宽：被 popAllActivity、系统收栈、子页面链式返回
        // 引起的 finish 都会命中，进程照样被无声杀掉。
        // 现在只认「用户双击返回」这一个显式标记，其它情况按正常的 Activity 销毁处理。
        if (isUserExit || GlassesApplication.application.isExitLogin()) {
            JL_Log.i(TAG, "onDestroy", "exit process")
            exitProcess(0)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String?>,
        grantResults: IntArray,
        deviceId: Int
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults, deviceId)
        onRequestPermissionsResult(requestCode, grantResults)
    }

    private fun initUI() {
        binding.vp2Container.isUserInputEnabled = false
        binding.vp2Container.adapter =
            ViewPagerAdapter(supportFragmentManager, lifecycle, fragmentCreators)
        binding.vp2Container.offscreenPageLimit = 2
        //底部栏是切换 Tab 的唯一入口（已禁用手势滑动），此处是它与 ViewPager 的唯一同步点。
        //Material 的 setSelectedItemId 对同一项也会回调，靠 currentItem 比较做幂等。
        binding.bnvBottomBar.setOnItemSelectedListener(NavigationBarView.OnItemSelectedListener {
            val index = when (it.itemId) {
                R.id.tabAI -> TAB_AI
                R.id.tabGallery -> TAB_GALLERY
                R.id.tabMine -> TAB_MINE
                else -> TAB_GLASSES
            }
            if (binding.vp2Container.currentItem != index) {
                //文件导入过程中不允许直接切走，需用户确认中止（返回 false 会阻止本次切换）
                if (index != TAB_GALLERY && isGalleryImporting()) {
                    confirmLeaveGalleryWhileImporting {
                        binding.vp2Container.setCurrentItem(index, false)
                        handleTabChanged(index)
                    }
                    return@OnItemSelectedListener false
                }
                binding.vp2Container.setCurrentItem(index, false)
                handleTabChanged(index)
            }
            return@OnItemSelectedListener true
        })


        // EditTabView 操作按钮点击监听
        binding.editTabView.setOnActionClickListener(object : EditTabView.OnActionClickListener {
            override fun onSaveClick() {
                galleryFragment()?.onEditSaveClick()
            }

            override fun onShareClick() {
                galleryFragment()?.onEditShareClick()
            }

            override fun onFavoriteClick(isFavorite: Boolean) {
                galleryFragment()?.onEditFavoriteClick(isFavorite)
            }

            override fun onDeleteClick() {
                galleryFragment()?.onEditDeleteClick()
            }
        })
        appUpdateViewModel.checkAppUpdate()
    }

    /**
     * 观察设备模式协调指令（设备进入 PC 从机模式时跳转相册页）
     */
    private fun observeDeviceMode() {
        mainViewModel.gotoGalleryMLD.observe(this) { needGoto ->
            if (needGoto == true) {
                mainViewModel.onGotoGalleryConsumed()
                goToGallery()
            }
        }
    }

    /**
     * 底部 Tab 变化时的业务处理
     *
     * 进入相册 Tab 时尝试把设备切到 PC 从机模式；离开相册 Tab 时切回蓝牙模式。
     */
    private fun handleTabChanged(index: Int) {
        val from = lastTabIndex
        if (from == index) return
        lastTabIndex = index
        if (index == TAB_GALLERY) {
            mainViewModel.onGalleryTabEntered()
        } else if (from == TAB_GALLERY) {
            mainViewModel.onGalleryTabLeft()
        }
    }

    /**
     * 相册页是否正在同步设备文件
     *
     * 问 UsbManager 而不是回头强转相册页：同步是后台单例在做，页面是否存在不影响它是否在跑。
     */
    private fun isGalleryImporting(): Boolean = UsbManager.isSyncing()

    /**
     * 取界面上真正在跑的相册页，没挂上去就返回 null。
     *
     * 必须回 FragmentManager 里找，不能自己缓存 Fragment 实例：Activity 带 savedInstanceState 重建时
     * （进程被杀后从最近任务恢复、切深色模式等），FragmentStateAdapter 恢复出来的是 FragmentManager
     * 里的旧实例，自己 new 的那份从没被 attach 过，拿它调相册页的方法会踩空 lateinit 成员。
     */
    private fun galleryFragment(): GalleryFragment? =
        supportFragmentManager.fragments.filterIsInstance<GalleryFragment>()
            .firstOrNull { it.isAdded }

    /**
     * 导入过程中用户尝试离开：二次确认是否中止导入
     *
     * 切 Tab（本类调用）与按返回键（相册页的返回键拦截调用）共用同一套确认。返回键那条不给
     * [onConfirmed]：确认中止后就停在原地——相册是底部 Tab，在它上面按返回不等于「离开」。
     *
     * @param onConfirmed 确认中止导入后要执行的动作
     */
    fun confirmLeaveGalleryWhileImporting(onConfirmed: (() -> Unit)? = null) {
        val tag = "ImportingCancelDialog"
        //防止连续点击弹出多个确认框
        if (supportFragmentManager.findFragmentByTag(tag) != null) return
        TipsDialog.Builder()
            .title(getString(R.string.tips))
            .content(getString(R.string.importing_cancel_confirm))
            .cancelBtn(getString(R.string.cancel)) { _, _ ->
                //留在相册页，继续导入
            }
            .confirmBtn(getString(R.string.confirm)) { _, _ ->
                galleryFragment()?.cancelImport()
                onConfirmed?.invoke()
            }
            .build()
            .show(supportFragmentManager, tag)
    }

    /**
     * 跳转到相册页
     *
     * 由 [MainViewModel] 在设备进入 PC 从机模式时调用。无论用户当前停留在哪个页面，
     * 都先关闭所有压在 MainActivity 之上的子页面，再切到相册 Tab，
     * 确保用户看到的就是相册导入页，且返回键不会退回旧页面。
     */
    fun goToGallery() {
        if (!isValid) return
        //设备进入 PC 从机模式会主动把界面收敛到相册页: 这条链路会关掉压在 MainActivity 上的子页面,
        //排查「页面莫名关闭」时要能看出是设备触发的
        JL_Log.i(TAG, "goToGallery", "device enter pc slave mode")
        ActivityManager.getInstance().finishOthers(MainActivity::class.java)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            switchToGalleryTab()
        } else {
            //MainActivity 不在前台：关闭子页后它会回到前台，
            //切 Tab 交给 onResume，避免在后台提交 ViewPager2 的 Fragment 事务
            pendingGotoGallery = true
        }
    }

    /**
     * 退出应用（强制升级下用户确认放弃更新时调用）
     *
     * 置位 [isUserExit] 只是为了保留 onDestroy 日志里的归因线索（区分「用户退出」与「系统收栈」）；
     * 真正的退出交给 [ActivityManager.exitApp] —— 同一条路径「关于」页也要用（触发点不在本 Activity 上）。
     */
    fun exitApp() {
        JL_Log.i(TAG, "exitApp", "user declined the forced update, exit app.")
        isUserExit = true
        ActivityManager.getInstance().exitApp()
    }

    /**
     * 把底部栏切到相册 Tab（会同步 ViewPager2 并触发 Tab 业务回调）
     */
    private fun switchToGalleryTab() {
        if (binding.vp2Container.currentItem != TAB_GALLERY) {
            binding.bnvBottomBar.selectedItemId = R.id.tabGallery
        }
    }

    private fun observeUpdateState() {
        appUpdateViewModel.updateStateMLD.observe(this) { state ->
            when (state?.state) {
                StateResult.STATE_STOP -> {
                    val updateInfo = state.data
                    if (state.code == 0 && updateInfo != null && updateInfo.buildHaveNewVersion) {
                        JL_Log.d("MainActivity", "observeUpdateState", "Update available: ${Gson().toJson(updateInfo)}")
                        val version = updateInfo.buildVersion ?: ""
                        val updateDesc = updateInfo.buildUpdateDescription ?: ""
                        val downloadUrl = updateInfo.downloadURL ?: ""
                        val needForce = updateInfo.needForceUpdate

                        // 记录弹窗（非强制更新时，同版本同一天不再弹）
                        if (!needForce) {
                            appUpdateViewModel.recordDismiss(updateInfo)
                        }

                        AppUpdateCheckDialog.show(
                            fragmentManager = supportFragmentManager,
                            version = version,
                            updateDescription = updateDesc,
                            downloadURL = downloadUrl,
                            downloadPageUrl = updateInfo.appUrl ?: "",
                            forceUpdate = needForce,
                            onUpdateClick = {
                                openAppUpdate(
                                    downloadPageUrl = updateInfo.appUrl,
                                    downloadUrl = downloadUrl
                                )
                            },
                            onExitApp = { exitApp() }
                        )
                    }
                }
            }
        }
    }

    /**
     * 显示编辑 TabView，覆盖 BottomNavigationView
     */
    fun showEditTabs() {
        Log.d("MainActivity", "showEditTabs")
        binding.editTabView.visibility = View.VISIBLE
        binding.bnvBottomBar.visibility = View.INVISIBLE
    }

    /**
     * 隐藏编辑 TabView，恢复 BottomNavigationView
     */
    fun hideEditTabs() {
        binding.editTabView.visibility = View.GONE
        binding.bnvBottomBar.visibility = View.VISIBLE
    }

    fun onFavoriteChange(isFavorite: Boolean) {
        binding.editTabView.setFavorite(isFavorite)
    }

    /**
     * 尝试启动前台服务
     */
    fun tryToStartForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            && !PermissionUtil.isConnectBtPermissionGrant(this)
        ) {
            JL_Log.d(
                TAG, "tryToStartForegroundService",
                "BLUETOOTH_CONNECT not granted, skip"
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onPostNotificationPermissionGrantWithPermissionCheck()
            return
        }
        startForegroundService()
    }

    /**
     * 启动前台服务
     *
     * Android 14+（API 34+）系统对 `connectedDevice` 类型的前台服务进行了严格的权限检查，
     * 调用 [android.app.Service.startForeground] 时必须已授予
     * [Manifest.permission.BLUETOOTH_CONNECT] 运行时权限，否则会抛出 SecurityException 导致崩溃。
     * 低于 API 34 的版本不受此限制。
     * 权限不足时静默跳过，等待 GlassesFragment 授权后重试。
     */
    private fun startForegroundService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            && !PermissionUtil.isConnectBtPermissionGrant(this)
        ) {
            JL_Log.d(
                TAG, "startForegroundService",
                "BLUETOOTH_CONNECT permission not granted, skip starting foreground service"
            )
            return
        }
        ForegroundService.startCheckNotificationService(this)
    }
}