package com.together.music

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** SDK smoke only: no pairing, music, user-data reads/writes, or security-rule changes. */
@RunWith(AndroidJUnit4::class)
class FirebaseSdkConnectivityTest {
    @Test fun firebaseInitializesFromGeneratedConfiguration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = FirebaseApp.getInstance()
        val resource = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        assertTrue("Google Services did not generate the app ID resource", resource != 0)
        assertEquals(context.getString(resource), app.options.applicationId)
        assertFalse(app.options.projectId.isNullOrBlank())
        assertFalse(app.options.databaseUrl.isNullOrBlank())
        assertSame(app, FirebaseAuth.getInstance().app)
        assertNotNull(FirebaseDatabase.getInstance().reference)
    }

    @Test fun anonymousAuthenticationConnects() {
        // Preserve an existing authenticated identity; otherwise establish this phone's anonymous identity.
        val auth = FirebaseAuth.getInstance()
        val user = auth.currentUser ?: Tasks.await(auth.signInAnonymously(), 30, TimeUnit.SECONDS).user
        assertNotNull("Anonymous sign-in returned no user", user)
    }

    @Test fun realtimeDatabaseTransportConnects() {
        val connected = CountDownLatch(1)
        val reference = FirebaseDatabase.getInstance().getReference(".info/connected")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) == true) connected.countDown()
            }
            override fun onCancelled(error: DatabaseError) = Unit
        }
        reference.addValueEventListener(listener)
        try {
            assertTrue("Realtime Database transport did not connect within 30 seconds. No database rules were changed.", connected.await(30, TimeUnit.SECONDS))
        } finally { reference.removeEventListener(listener) }
    }
}
