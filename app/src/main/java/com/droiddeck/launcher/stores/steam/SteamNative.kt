package com.droiddeck.launcher.stores.steam

/** See JNI.md. A login is account, SteamID64 and token, a line each. */
object SteamNative {
    @JvmStatic external fun nativeSavedLogin(steamRootsJson: String, registryVdfPath: String): ByteArray?
    @JvmStatic external fun nativeSignIn(login: ByteArray, caBundlePath: String): String
    @JvmStatic external fun nativeSignedIn(): Boolean
    @JvmStatic external fun nativeSignOut()
    @JvmStatic external fun nativeAuthQr(device: String, caBundlePath: String): String
    @JvmStatic external fun nativeAuthPassword(account: String, password: ByteArray, device: String, caBundlePath: String): String
    @JvmStatic external fun nativeAuthCode(code: String, kind: String): String
    @JvmStatic external fun nativeAuthPoll(): String
    @JvmStatic external fun nativeAuthLogin(): ByteArray?
    @JvmStatic external fun nativeAuthCancel()
    @JvmStatic external fun nativeLibrary(): String
    @JvmStatic external fun nativeLaunchOptions(appId: Int): String
    @JvmStatic external fun nativeBuilds(appIdsJson: String): String
    @JvmStatic external fun nativeCloud(appId: Int, requestJson: String): String
    @JvmStatic external fun nativePeople(since: Long, waitMs: Int): String
    @JvmStatic external fun nativeShowAs(state: Int): Boolean
    @JvmStatic external fun nativePlayed(recent: Int): String
    /** The answer holds a secret: it is only for the cookies of Steam's pages. */
    @JvmStatic external fun nativeWebToken(login: ByteArray): String
    @JvmStatic external fun nativePlan(appId: Int, language: String): String
    @JvmStatic external fun nativeStart(appId: Int, language: String, steamRoot: String, gameLibraryHost: String, gameLibraryGuest: String, libraryRootsJson: String, journalDir: String, caBundlePath: String, maxWorkers: Int, processWorkers: Int, listener: Any): Long
    @JvmStatic external fun nativePlanFor(appId: Int, language: String, os: String, branch: String): String
    @JvmStatic external fun nativeExport(appId: Int, language: String, os: String, branch: String, targetDir: String, journalDir: String, caBundlePath: String, maxWorkers: Int, processWorkers: Int, listener: Any): Long
    @JvmStatic external fun nativeCancel(handle: Long)
    @JvmStatic external fun nativeRelease(handle: Long)
    @JvmStatic external fun nativeUninstall(appId: Int, steamRoot: String, gameLibraryHost: String, gameLibraryGuest: String, libraryRootsJson: String): String
}
