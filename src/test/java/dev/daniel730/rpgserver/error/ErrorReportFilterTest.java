package dev.daniel730.rpgserver.error;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ErrorReportFilterTest {

    @Test
    public void consoleCommandsBeforeTheWorldsAreLoadedAreNotReported() {
        NullPointerException tooEarly = new NullPointerException("Cannot invoke \"net.minecraft.server.level.ServerLevel"
                + ".getGameRules()\" because the return value of \"net.minecraft.commands.CommandSourceStack.getLevel()\""
                + " is null");
        assertTrue(ErrorReportService.shouldIgnore(tooEarly, "Command exception: /plugins"));
        assertTrue(ErrorReportService.shouldIgnore(new RuntimeException(tooEarly), "Command exception: /save-on"));
    }

    @Test
    public void otherNullPointersAreStillReported() {
        assertFalse(ErrorReportService.shouldIgnore(new NullPointerException("Cannot invoke \"Town.getName()\""),
                "Command exception: /obra"));
        assertFalse(ErrorReportService.shouldIgnore(new NullPointerException(), null));
    }
}
