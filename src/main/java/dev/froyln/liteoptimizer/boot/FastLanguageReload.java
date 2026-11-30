package dev.froyln.liteoptimizer.boot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiLanguage;

/**
 * Coordinates Language Reload ({@code boot/fast_language_reload}) without conflicting with
 * UsefulMod's {@code @Redirect} on {@code GuiLanguage$List.elementClicked}.
 *
 * <p>When {@code LanguageManager.setCurrentLanguage} is called from {@link GuiLanguage}, this
 * marks a fast-switch flag. {@code Minecraft.refreshResources()} then reloads only
 * {@code LanguageManager} and {@code SearchTreeManager} (instead of rebuilding textures, models,
 * and OpenAL). If another mod (like UsefulMod) already intercepted {@code refreshResources}, the
 * flag is consumed after {@code LanguageManager.onResourceManagerReload} to still refresh
 * {@code SearchTreeManager}.
 */
public final class FastLanguageReload {
    private static boolean pendingSwitch;
    private static boolean searchTreeRefreshed;

    private FastLanguageReload() {
    }

    public static void onSetCurrentLanguage() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.currentScreen instanceof GuiLanguage) {
            pendingSwitch = true;
            searchTreeRefreshed = false;
        }
    }

    public static boolean consumePendingForRefreshResources() {
        if (!pendingSwitch) {
            return false;
        }
        pendingSwitch = false;
        searchTreeRefreshed = true;
        return true;
    }

    public static boolean consumePendingAfterLanguageReload() {
        if (!pendingSwitch || searchTreeRefreshed) {
            return false;
        }
        pendingSwitch = false;
        searchTreeRefreshed = true;
        return true;
    }
}
