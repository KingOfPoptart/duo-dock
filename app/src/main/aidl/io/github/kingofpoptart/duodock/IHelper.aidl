package io.github.kingofpoptart.duodock;

interface IHelper {
    /** Monitor, stored settings and pending confirmation, as JSON. */
    String getState() = 1;
    void setAutoApply(boolean on) = 2;
    /** Saves and applies the settings for one monitor. New resolutions are undone unless confirm() follows. */
    void apply(String monitorKey, String profileJson) = 3;
    void autoFix() = 4;
    void confirm() = 5;
    void undo() = 6;
    void stop() = 7;
    /** Forgets all settings and returns monitor handling to the firmware. */
    void restoreDefaults() = 8;
    void setKeepSecond(boolean on) = 9;
    void setLidSleep(boolean on) = 10;
    void turnOnBottom() = 11;
    void setMatchRate(boolean on) = 12;
    void reconnectMonitor() = 13;
    void resetScreens() = 14;
    /** Closes all apps. */
    void restartDisplays() = 15;
    /** Readings from the display driver, as text. */
    String getDriver() = 16;
}
