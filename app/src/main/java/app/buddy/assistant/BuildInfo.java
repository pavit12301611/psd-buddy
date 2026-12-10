package app.buddy.assistant;

/** Single source of the app version; read by build.sh and app/build.gradle.kts. */
final class BuildInfo {
    static final String APP_NAME = "Kiki";
    static final String VERSION = "3.6.1";
    static final int VERSION_CODE = 412;

    private BuildInfo() {
    }
}
