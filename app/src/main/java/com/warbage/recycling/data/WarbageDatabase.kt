package com.warbage.recycling.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.warbage.recycling.data.dao.LotDao
import com.warbage.recycling.data.dao.MaterialDao
import com.warbage.recycling.data.dao.RecyclerDao
import com.warbage.recycling.data.dao.RequestDao
import com.warbage.recycling.data.dao.UpgradeRequestDao
import com.warbage.recycling.data.dao.UserDao
import com.warbage.recycling.data.entity.LotEntity
import com.warbage.recycling.data.entity.MaterialEntity
import com.warbage.recycling.data.entity.RecyclerEntity
import com.warbage.recycling.data.entity.RequestEntity
import com.warbage.recycling.data.entity.UpgradeRequestEntity
import com.warbage.recycling.data.entity.UserEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        MaterialEntity::class,
        RecyclerEntity::class,
        LotEntity::class,
        RequestEntity::class,
        UserEntity::class,
        UpgradeRequestEntity::class
    ],
    version = 10,
    exportSchema = true
)
abstract class WarbageDatabase : RoomDatabase() {

    abstract fun materialDao(): MaterialDao
    abstract fun recyclerDao(): RecyclerDao
    abstract fun lotDao(): LotDao
    abstract fun requestDao(): RequestDao
    abstract fun userDao(): UserDao
    abstract fun upgradeRequestDao(): UpgradeRequestDao

    companion object {
        @Volatile
        private var INSTANCE: WarbageDatabase? = null

        fun getDatabase(context: Context): WarbageDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    WarbageDatabase::class.java,
                    "warbage_database"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .addCallback(PrepopulateCallback())
                    .build()
                INSTANCE = instance
                instance
            }
        }
        private val seedMutex = Mutex()
    }

    private class PrepopulateCallback : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            triggerSeed()
        }

        override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
            super.onDestructiveMigration(db)
            triggerSeed()
        }

        override fun onOpen(db: SupportSQLiteDatabase) {
            super.onOpen(db)
            triggerSeed()
        }

        private fun triggerSeed() {
            INSTANCE?.let { database ->
                CoroutineScope(Dispatchers.IO).launch {
                    seedMutex.withLock {
                        if (database.materialDao().getMaxId() == null) {
                            populateMaterials(database.materialDao())
                        }
                        populateRecyclersIfMissing(database.recyclerDao())
                    }
                }
            }
        }

        private suspend fun populateMaterials(dao: MaterialDao) {
            dao.insertAll(
                listOf(
                    MaterialEntity(
                        id = 1,
                        name = "Battery",
                        description = "Li-ion, lead-acid, and general batteries",
                        minPrice = 80,
                        maxPrice = 120,
                        unit = "kg",
                        icon = "🔋"
                    ),
                    MaterialEntity(
                        id = 2,
                        name = "Keyboard",
                        description = "Computer keyboards and input peripherals",
                        minPrice = 10,
                        maxPrice = 30,
                        unit = "kg",
                        icon = "⌨️"
                    ),
                    MaterialEntity(
                        id = 3,
                        name = "Microwave",
                        description = "Microwave ovens and heavy appliances",
                        minPrice = 40,
                        maxPrice = 70,
                        unit = "kg",
                        icon = "♨️"
                    ),
                    MaterialEntity(
                        id = 4,
                        name = "Mobile",
                        description = "Smartphones and mobile phones",
                        minPrice = 200,
                        maxPrice = 400,
                        unit = "piece",
                        icon = "📱"
                    ),
                    MaterialEntity(
                        id = 5,
                        name = "Mouse",
                        description = "Computer mice and small peripherals",
                        minPrice = 5,
                        maxPrice = 15,
                        unit = "kg",
                        icon = "🖱️"
                    ),
                    MaterialEntity(
                        id = 6,
                        name = "PCB",
                        description = "Printed Circuit Boards from electronics",
                        minPrice = 450,
                        maxPrice = 600,
                        unit = "kg",
                        icon = "📟"
                    ),
                    MaterialEntity(
                        id = 7,
                        name = "Player",
                        description = "Media players, DVD players, and audio devices",
                        minPrice = 20,
                        maxPrice = 50,
                        unit = "kg",
                        icon = "▶️"
                    ),
                    MaterialEntity(
                        id = 8,
                        name = "Printer",
                        description = "Printers, scanners, and imaging devices",
                        minPrice = 20,
                        maxPrice = 50,
                        unit = "kg",
                        icon = "🖨️"
                    ),
                    MaterialEntity(
                        id = 9,
                        name = "Television",
                        description = "TVs, monitors, and large display panels",
                        minPrice = 60,
                        maxPrice = 100,
                        unit = "kg",
                        icon = "📺"
                    ),
                    MaterialEntity(
                        id = 10,
                        name = "Washing Machine",
                        description = "Washing machines and major home appliances",
                        minPrice = 30,
                        maxPrice = 60,
                        unit = "kg",
                        icon = "🧺"
                    )
                )
            )
        }

        private suspend fun populateRecyclersIfMissing(dao: RecyclerDao) {
            val seedRecyclers = listOf(
                RecyclerEntity(
                    name = "Demo Recycler",
                    location = "Andheri East, Mumbai, MH",
                    latitude = 19.1136,
                    longitude = 72.8697,
                    materials = "PCB, Battery, Mobile, Cables",
                    pricePerKg = 550,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "GreenCircuit Recovery Pvt. Ltd.",
                    location = "Okhla Phase II, New Delhi, DL",
                    latitude = 28.5355,
                    longitude = 77.2732,
                    materials = "PCB, Mobile, Battery, Printer",
                    pricePerKg = 520,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Namma E-Waste Solutions",
                    location = "Peenya Industrial Area, Bengaluru, KA",
                    latitude = 13.0285,
                    longitude = 77.5197,
                    materials = "PCB, Mobile, Keyboard, Mouse",
                    pricePerKg = 580,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Sahyadri Eco-Metals & IT",
                    location = "Bhosari MIDC, Pune, MH",
                    latitude = 18.6298,
                    longitude = 73.8474,
                    materials = "Battery, PCB, Television, Microwave",
                    pricePerKg = 490,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Deccan Urban Miners",
                    location = "Jeedimetla IDA, Hyderabad, TS",
                    latitude = 17.5186,
                    longitude = 78.4488,
                    materials = "Mobile, PCB, Battery, Player",
                    pricePerKg = 540,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Coromandel CleanTech Yard",
                    location = "Ambattur Industrial Estate, Chennai, TN",
                    latitude = 13.1143,
                    longitude = 80.1548,
                    materials = "Washing Machine, Microwave, Television, Printer",
                    pricePerKg = 430,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Sabarmati Green Scrap Co.",
                    location = "Naroda GIDC, Ahmedabad, GJ",
                    latitude = 23.0736,
                    longitude = 72.6487,
                    materials = "Battery, PCB, Television, Cables",
                    pricePerKg = 475,
                    authorized = true
                ),
                RecyclerEntity(
                    name = "Bengal Circular E-Care",
                    location = "Salt Lake Sector V, Kolkata, WB",
                    latitude = 22.5726,
                    longitude = 88.4312,
                    materials = "Mobile, Keyboard, Mouse, Printer",
                    pricePerKg = 460,
                    authorized = false
                ),
                RecyclerEntity(
                    name = "Pink City E-Recovery",
                    location = "Vishwakarma Industrial Area, Jaipur, RJ",
                    latitude = 26.9855,
                    longitude = 75.7746,
                    materials = "Television, Microwave, Washing Machine, Battery",
                    pricePerKg = 410,
                    authorized = false
                ),
                RecyclerEntity(
                    name = "Kochi Backwater Recyclers",
                    location = "Kalamassery Industrial Estate, Kochi, KL",
                    latitude = 10.0531,
                    longitude = 76.3528,
                    materials = "PCB, Battery, Mobile, Player",
                    pricePerKg = 510,
                    authorized = true
                )
            )

            val existingNames = dao.getAllRecyclersOnce()
                .map { it.name.trim().lowercase() }
                .toSet()
            val missing = seedRecyclers.filter { it.name.trim().lowercase() !in existingNames }
            if (missing.isNotEmpty()) {
                dao.insertAll(missing)
            }
        }
    }
}
