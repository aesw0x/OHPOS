package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [MenuItem::class, Bill::class, BillItem::class, SavedPrinter::class, RestaurantProfile::class, DailyClosure::class],
    version = 14,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun menuDao(): MenuDao
    abstract fun billDao(): BillDao
    abstract fun printerDao(): PrinterDao
    abstract fun restaurantProfileDao(): RestaurantProfileDao
    abstract fun dailyClosureDao(): DailyClosureDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_timestamp` ON `bills` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_state_timestamp` ON `bills` (`state`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_closures_closedAtTimestamp` ON `daily_closures` (`closedAtTimestamp`)")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE bills SET state = 'CANCELLED', isDeleted = 1 WHERE state = 'PENDING_DELETION'")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN invoiceNumber TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE bills SET invoiceNumber = CAST(id AS TEXT) WHERE invoiceNumber = ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bills_invoiceNumber` ON `bills` (`invoiceNumber`)")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN isGstInclusive INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    UPDATE bills SET isGstInclusive = 1
                    WHERE gstAmount > 0 AND ABS(totalAmount - COALESCE((SELECT SUM(price * quantity) FROM bill_items WHERE bill_items.billId = bills.id), 0) + discountAmount) <= 0.51
                    """.trimIndent()
                )
                db.execSQL("DELETE FROM bill_items WHERE billId NOT IN (SELECT id FROM bills)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bill_items_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `billId` INTEGER NOT NULL,
                        `menuItemId` INTEGER NOT NULL,
                        `menuItemName` TEXT NOT NULL,
                        `menuItemCategory` TEXT NOT NULL,
                        `quantity` INTEGER NOT NULL,
                        `price` REAL NOT NULL,
                        FOREIGN KEY(`billId`) REFERENCES `bills`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `bill_items_new` (`id`, `billId`, `menuItemId`, `menuItemName`, `menuItemCategory`, `quantity`, `price`)
                    SELECT `id`, `billId`, `menuItemId`, `menuItemName`, `menuItemCategory`, `quantity`, `price` FROM `bill_items`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `bill_items`")
                db.execSQL("ALTER TABLE `bill_items_new` RENAME TO `bill_items`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bill_items_billId` ON `bill_items` (`billId`)")
                db.execSQL(
                    """
                    DELETE FROM `daily_closures`
                    WHERE `id` NOT IN (SELECT MAX(`id`) FROM `daily_closures` GROUP BY `dateString`)
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_daily_closures_dateString` ON `daily_closures` (`dateString`)")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN gstRatePercent REAL NOT NULL DEFAULT 5.0")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `daily_closures` (
                        `id` INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, 
                        `dateString` TEXT NOT NULL, 
                        `closedAtTimestamp` INTEGER NOT NULL, 
                        `totalOrders` INTEGER NOT NULL, 
                        `totalSales` REAL NOT NULL, 
                        `pdfFilePath` TEXT
                    )
                """.trimIndent())

                db.execSQL("ALTER TABLE bills ADD COLUMN paymentMethod TEXT NOT NULL DEFAULT 'CASH'")
                db.execSQL("ALTER TABLE bills ADD COLUMN gstAmount REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE bills ADD COLUMN discountAmount REAL NOT NULL DEFAULT 0.0")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `restaurant_profile` (
                        `id` INTEGER NOT NULL, 
                        `name` TEXT NOT NULL, 
                        `businessType` TEXT NOT NULL, 
                        `phone` TEXT NOT NULL, 
                        `email` TEXT NOT NULL, 
                        `address` TEXT NOT NULL, 
                        `gstNumber` TEXT NOT NULL, 
                        `openingTime` TEXT NOT NULL, 
                        `closingTime` TEXT NOT NULL, 
                        `logoUri` TEXT, 
                        PRIMARY KEY(`id`)
                    )
                """.trimIndent())
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // No-op to preserve null deliveryPrices
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE bills ADD COLUMN state TEXT NOT NULL DEFAULT 'ACTIVE'")
                db.execSQL("UPDATE bills SET state = 'PENDING_DELETION' WHERE isDeleted = 1")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE menu_items ADD COLUMN deliveryPrice REAL")
                database.execSQL("ALTER TABLE bills ADD COLUMN orderMode TEXT NOT NULL DEFAULT 'Restaurant'")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "app_database"
                )
                    .addMigrations(
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14
                    )
                    .fallbackToDestructiveMigrationFrom(1, 2, 3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
