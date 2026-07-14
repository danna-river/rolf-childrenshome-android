package org.rolf.field.core.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.rolf.field.core.data.childEntityOf
import org.rolf.field.core.model.ChildFields

@RunWith(AndroidJUnit4::class)
class RolfDatabaseSmokeTest {

    private lateinit var db: RolfDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RolfDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `stores and searches child rows`() = runTest {
        db.countryDao().upsertAll(listOf(CountryEntity("Kenya", "KE")))
        db.childDao().upsert(
            childEntityOf(
                localId = "child-1",
                serverId = "child-1",
                rolfId = "KE-0001",
                fields = ChildFields(
                    firstName = "Amani",
                    lastName = "Ochieng",
                    country = "Kenya",
                    careerAspiration = "Doctor",
                    favoriteSubject = "Science",
                    hobby = "Football",
                ),
            ),
        )

        assertEquals("Amani", db.childDao().getChild("child-1")?.firstName)
        assertEquals(1, db.childDao().observeChildren("KE-0001").first().size)
        assertEquals(1, db.countryDao().getAll().size)
    }
}
