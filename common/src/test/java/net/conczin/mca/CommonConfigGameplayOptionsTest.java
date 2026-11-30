package net.conczin.mca;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CommonConfigGameplayOptionsTest {
    private static final Gson GSON = new Gson();

    @Test
    void publicSkinContributionsAreOptInAndDoNotChangeManagePermission() {
        CommonConfig defaults = new CommonConfig();
        assertFalse(defaults.allowEveryoneToAddContentGlobally);
        assertEquals(3, defaults.addContentGloballyPermissionLevel);

        CommonConfig contributionsAllowed = GSON.fromJson("""
                {
                  "allowEveryoneToAddContentGlobally": true,
                  "addContentGloballyPermissionLevel": 4
                }
                """, CommonConfig.class);
        assertTrue(contributionsAllowed.allowEveryoneToAddContentGlobally);
        assertEquals(4, contributionsAllowed.addContentGloballyPermissionLevel);
    }
}
