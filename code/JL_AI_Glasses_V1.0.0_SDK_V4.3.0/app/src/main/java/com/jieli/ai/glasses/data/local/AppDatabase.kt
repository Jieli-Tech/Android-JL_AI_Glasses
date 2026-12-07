package com.jieli.ai.glasses.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.jieli.ai.glasses.data.local.dao.ChatDao
import com.jieli.ai.glasses.data.local.dao.MediaCacheDao
import com.jieli.ai.glasses.data.local.dao.RecordInfoDao
import com.jieli.ai.glasses.data.local.dao.TranslationDao
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.data.model.media.MediaDurationCache
import com.jieli.ai.glasses.data.model.record.RecordInfoEntity
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSession

/**
 * AppDatabase
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译功能数据库
 */
@Database(
    entities = [
        TranslationSession::class,
        TranslationRecord::class,
        ChatSession::class,
        ChatRecord::class,
        MediaDurationCache::class,
        RecordInfoEntity::class
    ],
    version = 8,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun translationDao(): TranslationDao

    abstract fun chatDao(): ChatDao

    abstract fun mediaCacheDao(): MediaCacheDao

    abstract fun recordInfoDao(): RecordInfoDao

    companion object {
        private const val DATABASE_NAME = "ai_glasses_db"

        /**
         * v4 → v5: AI 对话会话表增加**设备会话号**列 (仅排查用, 见 [ChatSession.deviceSessionID])
         *
         * 老数据补默认值 -1(未知): 这个值只用于和设备端日志对照, 历史会话补不出来也不影响功能 ——
         * 库内归属一直是 [ChatSession.sessionID]。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE ChatSession ADD COLUMN deviceSessionID INTEGER NOT NULL DEFAULT -1"
                )
            }
        }

        /**
         * v5 → v6: 新增本地媒体时长缓存表 [MediaDurationCache]
         *
         * 纯缓存表, 老版本没有它不影响任何既有数据 —— 建空表即可, 首次解析视频后自然填上。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `MediaDurationCache` (" +
                            "`path` TEXT NOT NULL, " +
                            "`mac` TEXT NOT NULL, " +
                            "`duration` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`path`))"
                )
            }
        }

        /**
         * v6 → v7: 对话记录表增加**应答标签**列 ([ChatRecord.replyTag])
         *
         * 落库的正文是剥掉 `<KEEP>`/`<END>` 之后的, 跨会话回灌历史要靠这一列找"上一个自然收尾点"。
         * 老数据补 `'<UNKNOWN>'`(未知): 补不出真实标签, 而回灌逻辑会**过滤掉 UNKNOWN** —— 也就是说
         * 升级前攒下的历史不会被当成上下文, 这是刻意的(宁可没有上下文, 也别把错的接上)。
         *
         * 默认值必须与 [ChatRecord.replyTag] 上的 `@ColumnInfo(defaultValue = ...)` 字面量一致,
         * 否则 Room 建表校验不过、启动即崩(同 [ChatSession.deviceSessionID] 的坑)。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE ChatRecord ADD COLUMN replyTag TEXT NOT NULL DEFAULT '<UNKNOWN>'"
                )
            }
        }

        /**
         * v7 → v8: 新增录音记录表 [RecordInfoEntity]
         *
         * 录音原本把元数据写在磁盘的 `meta_*.json` 里，这张表把它收进库（见
         * `docs/ai-record-storage-design.md`）。**老录音不迁移**：`meta.json` 不再被读取，
         * 升级后历史录音不出现在列表里，但磁盘文件都还在。
         *
         * 建空表即可 —— 列与主键顺序必须与 Room 生成的建表语句一致，否则启动即崩
         * （同 [MIGRATION_6_7] 的坑）。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `RecordInfo` (" +
                            "`deviceAddress` TEXT NOT NULL, " +
                            "`deviceFileName` TEXT NOT NULL, " +
                            "`displayName` TEXT NOT NULL, " +
                            "`timestamp` INTEGER NOT NULL, " +
                            "`duration` INTEGER NOT NULL, " +
                            "`type` INTEGER NOT NULL, " +
                            "`transcribeResultCode` INTEGER NOT NULL, " +
                            "`translateResultCode` INTEGER NOT NULL, " +
                            "`sourceLanguageCode` INTEGER NOT NULL, " +
                            "`translateEnable` INTEGER NOT NULL, " +
                            "`targetLanguageCode` INTEGER NOT NULL, " +
                            "`taskId` TEXT NOT NULL, " +
                            "`cluster` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`deviceAddress`, `deviceFileName`))"
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null


        fun isInit(): Boolean = instance != null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }

        fun destroyInstance() {
            instance?.close()
            instance = null
        }
    }
}
