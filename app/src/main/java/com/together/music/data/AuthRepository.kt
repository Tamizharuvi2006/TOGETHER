package com.together.music.data

import android.content.Context
import android.net.Uri
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.userProfileChangeRequest
import com.together.music.BuildConfig
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

data class AuthUser(
    val uid: String,
    val displayName: String,
    val email: String = "",
    val photoUrl: String = "",
    val emailVerified: Boolean = false
)

val BUILTIN_AVATAR_KEYS = listOf(
    "avatar:male_1",
    "avatar:male_2",
    "avatar:male_3",
    "avatar:female_1",
    "avatar:female_2",
    "avatar:female_3"
)

fun normalizeAvatarSelection(raw: String?): String {
    val clean = raw?.trim().orEmpty()
    return if (clean in BUILTIN_AVATAR_KEYS) clean else ""
}

private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

fun validateRegistrationInput(
    username: String,
    email: String,
    password: String,
    confirmPassword: String
): String? {
    val cleanName = username.trim()
    val cleanEmail = email.trim()
    return when {
        cleanName.length < 2 || cleanName.length > 32 -> "Choose a username between 2 and 32 characters."
        !EMAIL_REGEX.matches(cleanEmail) -> "Enter a valid email address."
        password.length < 6 -> "Password must be at least 6 characters."
        password != confirmPassword -> "Passwords do not match."
        else -> null
    }
}

fun validateLoginInput(email: String, password: String): String? {
    val cleanEmail = email.trim()
    return when {
        !EMAIL_REGEX.matches(cleanEmail) -> "Enter a valid email address."
        password.isEmpty() -> "Enter your password."
        else -> null
    }
}

fun validateEmailOnly(email: String): String? =
    if (EMAIL_REGEX.matches(email.trim())) null else "Enter a valid email address."

class FirebaseAuthHelper(private val appContext: Context) {
    private val auth: FirebaseAuth? = if (BuildConfig.FIREBASE_CONFIGURED) {
        runCatching { FirebaseAuth.getInstance() }.getOrNull()
    } else null

    fun currentUser(): AuthUser? = auth?.currentUser?.toAuthUser()

    fun observeAuthUser(): Flow<AuthUser?> = callbackFlow {
        val firebaseAuth = auth
        if (firebaseAuth == null) {
            trySend(null)
            close()
            return@callbackFlow
        }
        val listener = FirebaseAuth.AuthStateListener { instance ->
            trySend(instance.currentUser?.toAuthUser())
        }
        firebaseAuth.addAuthStateListener(listener)
        trySend(firebaseAuth.currentUser?.toAuthUser())
        awaitClose { firebaseAuth.removeAuthStateListener(listener) }
    }

    suspend fun register(
        username: String,
        email: String,
        password: String,
        confirmPassword: String,
        avatarKey: String
    ): AuthUser {
        validateRegistrationInput(username, email, password, confirmPassword)?.let { error(it) }
        val firebaseAuth = auth ?: error("Sign-in service is temporarily unavailable.")
        val cleanName = username.trim()
        val cleanEmail = email.trim()
        val selectedAvatar = normalizeAvatarSelection(avatarKey)

        val result = try {
            firebaseAuth.createUserWithEmailAndPassword(cleanEmail, password).await()
        } catch (e: FirebaseAuthUserCollisionException) {
            throw IllegalStateException("An account with this email already exists. Try signing in instead.", e)
        } catch (e: FirebaseAuthWeakPasswordException) {
            throw IllegalStateException("Password is too weak. Use at least 6 characters.", e)
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            throw IllegalStateException("Enter a valid email address.", e)
        }

        val user = result.user ?: error("Registration completed without a user profile.")
        val profileUpdates = userProfileChangeRequest {
            displayName = cleanName
            if (selectedAvatar.isNotEmpty()) photoUri = Uri.parse(selectedAvatar)
        }
        user.updateProfile(profileUpdates).await()
        runCatching { user.sendEmailVerification().await() }
        runCatching { user.reload().await() }

        return (firebaseAuth.currentUser ?: user).toAuthUser().copy(
            displayName = cleanName,
            photoUrl = selectedAvatar
        )
    }

    suspend fun login(email: String, password: String): AuthUser {
        validateLoginInput(email, password)?.let { error(it) }
        val firebaseAuth = auth ?: error("Sign-in service is temporarily unavailable.")
        val result = try {
            firebaseAuth.signInWithEmailAndPassword(email.trim(), password).await()
        } catch (e: FirebaseAuthInvalidUserException) {
            throw IllegalStateException("No account found for that email.", e)
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            throw IllegalStateException("Incorrect email or password.", e)
        }
        val user = result.user ?: error("Sign-in succeeded without a user profile.")
        runCatching { user.reload().await() }
        return (firebaseAuth.currentUser ?: user).toAuthUser()
    }

    suspend fun sendVerificationEmail() {
        val user = auth?.currentUser ?: error("Sign in first.")
        user.sendEmailVerification().await()
    }

    suspend fun reloadUser(): AuthUser? {
        val user = auth?.currentUser ?: return null
        user.reload().await()
        return auth.currentUser?.toAuthUser()
    }

    suspend fun sendPasswordReset(email: String) {
        validateEmailOnly(email)?.let { error(it) }
        val firebaseAuth = auth ?: error("Sign-in service is temporarily unavailable.")
        firebaseAuth.sendPasswordResetEmail(email.trim()).await()
    }

    suspend fun updateProfilePhoto(avatarKey: String): AuthUser {
        val user = auth?.currentUser ?: error("Sign in first.")
        val selectedAvatar = normalizeAvatarSelection(avatarKey)
        user.updateProfile(
            userProfileChangeRequest {
                photoUri = if (selectedAvatar.isNotEmpty()) Uri.parse(selectedAvatar) else null
            }
        ).await()
        return user.toAuthUser().copy(photoUrl = selectedAvatar)
    }

    suspend fun signOut(beforeSignOut: suspend () -> Unit) {
        runCatching { beforeSignOut() }
        auth?.signOut()
    }

    private fun FirebaseUser.toAuthUser(): AuthUser = AuthUser(
        uid = uid,
        displayName = displayName?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore('@')?.takeIf { it.isNotBlank() }
            ?: "TOGETHER User",
        email = email.orEmpty(),
        photoUrl = photoUrl?.toString().orEmpty(),
        emailVerified = isEmailVerified
    )
}
