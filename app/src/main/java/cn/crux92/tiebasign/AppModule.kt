package cn.crux92.tiebasign

import android.content.Context
import androidx.room.Room
import cn.crux92.tiebasign.core.sign.SignEngine
import cn.crux92.tiebasign.data.Prefs
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.AccountDao
import cn.crux92.tiebasign.data.db.AppDatabase
import cn.crux92.tiebasign.data.db.ForumDao
import cn.crux92.tiebasign.data.db.SignDao
import cn.crux92.tiebasign.service.SignSession
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DB_NAME)
            // v1 老用户升级链：新增 forum 表 → 补 sortIndex → 补展示字段
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
            )
            .build()

    @Provides
    fun provideAccountDao(db: AppDatabase): AccountDao = db.accountDao()

    @Provides
    fun provideSignDao(db: AppDatabase): SignDao = db.signDao()

    @Provides
    fun provideForumDao(db: AppDatabase): ForumDao = db.forumDao()

    @Provides
    @Singleton
    fun providePrefs(@ApplicationContext context: Context): Prefs = Prefs(context)

    @Provides
    @Singleton
    fun provideRepository(
        accountDao: AccountDao,
        signDao: SignDao,
        forumDao: ForumDao,
        prefs: Prefs,
    ): SignRepository = SignRepository(accountDao, signDao, forumDao, prefs)

    @Provides
    @Singleton
    fun provideSignEngine(repository: SignRepository): SignEngine = SignEngine(repository)

    @Provides
    @Singleton
    fun provideSignSession(
        repository: SignRepository,
        @ApplicationContext context: Context,
    ): SignSession = SignSession(repository, context)
}
