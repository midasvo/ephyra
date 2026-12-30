/**
 * CE-owned: the version of Ephyra. Releases follow semver and are tagged `v<NAME>`; the release
 * skill (.claude/skills/release) bumps NAME. Upstream's `Versions.APP_NAME` / `APP_CODE` are not
 * used, so syncing with Findroid never changes our version.
 */
object EphyraVersion {
    const val NAME = "2.12.0"

    private val parts =
        NAME.split(".").map { it.toInt() }.also {
            require(it.size == 3 && it[1] < 100 && it[2] < 100) { "NAME must be X.Y.Z with Y, Z < 100" }
        }
    val MAJOR = parts[0]
    val MINOR = parts[1]
    val PATCH = parts[2]

    /**
     * Phone versionCode (and TV + 1). Steps of 100 per patch leave room below the next version,
     * which the TV release uses: phone and TV share one application ID (ADR 0005).
     *
     * F-Droid's checkupdates parses CODE via regex: const val CODE = (\d+)
     */
    const val CODE = 2120000
    const val TV_CODE = 2120001

    init {
        val expected = MAJOR * 1_000_000 + MINOR * 10_000 + PATCH * 100
        check(CODE == expected) {
            "EphyraVersion.CODE ($CODE) must match MAJOR*1M + MINOR*10k + PATCH*100 ($expected)"
        }
        check(TV_CODE == expected + 1) {
            "EphyraVersion.TV_CODE ($TV_CODE) must match CODE + 1 (${expected + 1})"
        }
    }

    /**
     * The phone versionCode of release candidate [n] of this version (the TV one is + 1), ADR 0007
     * in docs/architecture/adr. A candidate installs over the last release and under its own, so
     * its codes fill the room below [CODE]: the last release is at most `CODE - 100` (phone) and
     * `CODE - 99` (TV), and candidate 49 ends at `CODE - 2` and `CODE - 1`.
     */
    fun rcCode(n: Int): Int {
        require(n in 1..49) { "A release candidate is rc.1 to rc.49, got rc.$n" }
        return CODE - 100 + 2 * n
    }
}
