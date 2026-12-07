package com.jieli.ai.glasses.util

/**
 * 业务数据根的持久化决策值
 *
 * [UNKNOWN] 还没有成功落定过；[INTERNAL] 是终态——一旦兜底到内部就不再回到外部，
 * 避免同一台机器上前后两次运行读写不同根导致列表「凭空少一半」（见 [StorageRootPolicy]）。
 */
enum class StorageRootMode { UNKNOWN, EXTERNAL, INTERNAL }

/**
 * 本次解析应该使用哪个根
 */
enum class StorageRootKind { EXTERNAL, INTERNAL, UNAVAILABLE }

/**
 * 决策所需的全部事实
 *
 * 刻意不依赖 Android：probe（`getExternalFilesDir`、`Environment`、`UserManager`）留在 [FileUtil]，
 * 这里只做纯判定，便于用普通 JVM 单测覆盖。
 *
 * @param persisted 上次落盘的决策
 * @param userUnlocked 用户是否已解锁（Direct Boot/锁定态下 CE 存储还不可用，不能据此判定「建不出目录」）
 * @param volumeReady 共享存储卷是否就绪
 * @param externalRootReady 外部应用目录是否真的拿到（`getExternalFilesDir` 非空且可用）
 * @param externalAppDirPresent `<公共根>/Android/data/<pkg>` 是否已经存在（老数据存在的证据）
 */
data class StorageRootFacts(
    val persisted: StorageRootMode,
    val userUnlocked: Boolean,
    val volumeReady: Boolean,
    val externalRootReady: Boolean,
    val externalAppDirPresent: Boolean,
)

/**
 * 决策结果
 *
 * @param kind 本次使用哪个根
 * @param persistMode 需要落盘的目标值；null 表示不写。[FileUtil] 只有在目标根真正拿到后才写，
 *   避免磁盘异常时把「内部」永久锁死。
 * @param reason 日志用，排查时能直接看出为什么走到这个分支
 */
data class StorageRootDecision(
    val kind: StorageRootKind,
    val persistMode: StorageRootMode?,
    val reason: String,
)

/**
 * 业务数据根的判定策略
 *
 * 背景：Pixel 7 Pro/Android 16 上系统属性 `sys.user.0.ce_available` 缺失，
 * `StorageManagerService.mkdirs` 拒绝为尚不存在的 `Android/data/<pkg>` 建目录，
 * `getExternalFilesDir()` 永远 null。App 自身无解（父目录无写权限），只能退回内部存储。
 *
 * 判定顺序（不要随意调整）：
 * 1. 已落盘 INTERNAL → 终态，外部恢复也不迁移；
 * 2. 外部根可用 → 外部优先；
 * 3. 曾成功用过外部 → 不可用时**不兜底**，保持「存储不可用」提示，避免老数据“消失”；
 * 4. 未解锁 / 卷未就绪 → 临时状态，不落盘，后续重试；
 * 5. 外部应用目录存在（老数据证据）→ 不可用时也不兜底，并补落盘 EXTERNAL；
 * 6. 其余（卷已挂载、用户已解锁、目录建不出）→ 内部兜底。
 */
object StorageRootPolicy {

    fun decide(facts: StorageRootFacts): StorageRootDecision {
        if (facts.persisted == StorageRootMode.INTERNAL) {
            return StorageRootDecision(StorageRootKind.INTERNAL, null, "persisted-internal")
        }
        if (facts.externalRootReady) {
            val persist = if (facts.persisted == StorageRootMode.EXTERNAL) {
                null
            } else {
                StorageRootMode.EXTERNAL
            }
            return StorageRootDecision(StorageRootKind.EXTERNAL, persist, "external-ready")
        }
        if (facts.persisted == StorageRootMode.EXTERNAL) {
            //曾经用过外部：宁可继续报存储不可用，也不切到空的内部目录让用户以为数据丢了
            return StorageRootDecision(
                StorageRootKind.UNAVAILABLE, null, "external-used-but-unavailable"
            )
        }
        if (!facts.userUnlocked) {
            return StorageRootDecision(StorageRootKind.UNAVAILABLE, null, "user-locked")
        }
        if (!facts.volumeReady) {
            return StorageRootDecision(StorageRootKind.UNAVAILABLE, null, "volume-not-ready")
        }
        if (facts.externalAppDirPresent) {
            //目录在、但这次拿不到（如卷临时异常）：老数据可能就在那里，不能兜底
            return StorageRootDecision(
                StorageRootKind.UNAVAILABLE, StorageRootMode.EXTERNAL, "external-dir-present"
            )
        }
        return StorageRootDecision(
            StorageRootKind.INTERNAL, StorageRootMode.INTERNAL, "mounted-but-app-dir-uncreatable"
        )
    }
}
