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
    version = 2,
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
    }
}
