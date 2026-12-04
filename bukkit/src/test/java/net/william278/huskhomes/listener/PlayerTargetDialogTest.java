package net.william278.huskhomes.listener;

import net.william278.huskhomes.listener.PlayerTargetDialog.TargetCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PlayerTargetDialogTest {

    @Test
    void matchesOnlyTheFiveBareCommands() {
        assertEquals(TargetCommand.TPA, TargetCommand.parse("/tpa"));
        assertEquals(TargetCommand.TRADE, TargetCommand.parse("/trade"));
        assertEquals(TargetCommand.MSG, TargetCommand.parse("/MSG "));
        assertEquals(TargetCommand.PAY, TargetCommand.parse("/pay"));
        assertEquals(TargetCommand.POINTS_PAY, TargetCommand.parse("/points  PAY "));
    }

    @Test
    void leavesCommandsWithArgumentsAndOtherAliasesAlone() {
        for (String original : new String[]{
                "/tpa Alex", "/trade Alex", "/msg Alex hi", "/pay Alex 10",
                "/points pay Alex", "/points pay Alex 10", "/points", "/points player",
                "/tpaaccept", "/tell Alex hi", "/vault:pay", "/huskhomes:tpa"
        }) {
            assertNull(TargetCommand.parse(original), original);
        }
    }

    @Test
    void prefillsTheOriginalCommandAndLeavesRoomForMissingArguments() {
        assertEquals("/tpa Alex", TargetCommand.TPA.suggestion("Alex"));
        assertEquals("/trade Alex", TargetCommand.TRADE.suggestion("Alex"));
        assertEquals("/msg Alex ", TargetCommand.MSG.suggestion("Alex"));
        assertEquals("/pay Alex ", TargetCommand.PAY.suggestion("Alex"));
        assertEquals("/points pay Alex ", TargetCommand.POINTS_PAY.suggestion("Alex"));
    }
}
