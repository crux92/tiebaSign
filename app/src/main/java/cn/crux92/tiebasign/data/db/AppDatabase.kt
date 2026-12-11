package cn.crux92.tiebasign.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * 从 v1 起步，v2 增加 `forum` 表（关注吧快照）。
 *
 * 刻意不复刻原项目 v40 的迁移历史 —— 那边 40 个版本里绝大多数是浏览功能的表，
 * 这里只有 4 张表，未来加字段直接写 Migration 即可。
 */
@Database(
    entities = [
        AccountEntity::class,
        SignRecordEntity::class,
        SignRunEntity::class,
        ForumEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun signDao(): SignDao
    abstract fun forumDao(): ForumDao

    companion object {
        const val DB_NAME = "tebasign.db"

        /**
         * v1 → v2：新增关注吧快照表。
         *
         * 纯增量，不动既有数据，用户的登录态和签到历史都保留。
         */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `forum` (
                        `id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        `uid` TEXT NOT NULL,
                        `forumId` TEXT NOT NULL,
                        `forumName` TEXT NOT NULL,
                        `level` INTEGER NOT NULL,
                        `serverSigned` INTEGER NOT NULL,
                        `syncedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_forum_uid_forumId` " +
                        "ON `forum` (`uid`, `forumId`)"
                )
            }
        }

        /**
         * v2 → v3：关注吧表增加 `sortIndex`，用于保持服务端返回顺序。
         *
         * 存量数据没有下标，统一填 0；下次刷新列表时会重新写入正确顺序。
         * 用户看不到明显差异——列表会短暂按 `id` 排序，刷新后即恢复。
         */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `sortIndex` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }
        /**
         * v3 → v4：关注吧表补充展示字段（头像 / 成员数 / 主题数 / 等级名）。
         *
         * 存量数据填默认值，详情页会先显示为空，用户手动刷新或下次冷启动同步后补齐。
         */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `avatar` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `memberCount` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `threadNum` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `levelName` TEXT NOT NULL DEFAULT ''"
                )
            }
        }
    /**
         * v4 → v5：两张表各加一列。
         *
         *  - `forum.contSignDays`：服务端返回的连续签到天数，见 [ForumEntity.contSignDays]
         *  - `sign_record.contSignDays`：签到响应里的连续天数，是回填 forum 表的数据源
         *
         * 存量行都填 -1（未知），不是 0 —— 0 天是合法的「漏签清零」。
         * 下次完整签到跑完会把真实值补上，无需用户做任何操作。
         */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `forum` ADD COLUMN `contSignDays` INTEGER NOT NULL DEFAULT -1"
                )
                db.execSQL(
                    "ALTER TABLE `sign_record` ADD COLUMN `contSignDays` INTEGER NOT NULL DEFAULT -1"
                )
            }
        }
    }
}
