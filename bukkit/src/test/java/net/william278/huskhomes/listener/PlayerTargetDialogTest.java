package net.william278.huskhomes.listener;

import net.william278.huskhomes.config.PlayerTargetCommands;
import net.william278.huskhomes.config.PlayerTargetCommands.Mode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlayerTargetDialogTest {

    @TempDir
    Path directory;

    @Test
    void loadsTheFiveDefaultsAndLeavesArgumentsAlone() throws Exception {
        Path file = directory.resolve("commands.yml");
        try (InputStream defaults = getClass().getResourceAsStream("/commands.yml")) {
            Files.copy(defaults, file);
        }
        PlayerTargetCommands commands = PlayerTargetCommands.load(file.toFile());

        assertEquals("/tpa Alex", commands.match("/tpa").suggestion("Alex"));
        assertEquals("/trade Alex", commands.match("/trade").suggestion("Alex"));
        assertEquals("/msg Alex ", commands.match("/MSG ").suggestion("Alex"));
        assertEquals("/pay Alex ", commands.match("/pay").suggestion("Alex"));
        assertEquals("/points pay Alex ", commands.match("/points  PAY ").suggestion("Alex"));
        for (String command : new String[]{"/tpa Alex", "/trade Alex", "/msg Alex hi", "/pay Alex 10",
                "/points pay Alex", "/points pay Alex 10", "/points", "/points player",
                "/tpaaccept", "/tell Alex hi", "/vault:pay", "/huskhomes:tpa", "pay"}) {
            assertNull(commands.match(command), command);
        }
    }

    @Test
    void usesCustomCommandsAndPreservesFullCommands() throws Exception {
        Path file = directory.resolve("commands.yml");
        Files.writeString(file, "commands:\n  /gift send:\n    title: Send a Gift\n"
                + "  /trade:\n    enabled: false\n  /tpahere:\n    append-space: false\n");
        PlayerTargetCommands commands = PlayerTargetCommands.load(file.toFile());

        assertEquals("Send a Gift", commands.match("/GIFT send").title());
        assertEquals("/gift send Alex ", commands.match("/gift send").suggestion("Alex"));
        assertNull(commands.match("/gift send Alex"));
        assertNull(commands.match("/gift"));
        assertNull(commands.match("/trade"));
        assertEquals("/tpahere Alex", commands.match("/tpahere").suggestion("Alex"));
        assertEquals("/tpahere", commands.match("/tpahere").title());
    }

    @Test
    void allowsAnEmptyListAndRejectsDuplicateSpellings() throws Exception {
        Path file = directory.resolve("commands.yml");
        Files.writeString(file, "commands: {}\n");
        assertNull(PlayerTargetCommands.load(file.toFile()).match("/tpa"));

        Files.writeString(file, "commands:\n  /points pay: {}\n  'POINTS  PAY': {}\n");
        assertThrows(IllegalArgumentException.class, () -> PlayerTargetCommands.load(file.toFile()));
    }

    @Test
    void appliesTheExistingConfigDefaultsAndExplicitModes() throws Exception {
        Path file = directory.resolve("commands.yml");
        Files.writeString(file, "commands:\n  /tpa: {}\n  /trade: {}\n  /msg: {}\n"
                + "  /pay: {}\n  /points pay: {}\n  /gift send:\n    mode: points\n");
        PlayerTargetCommands commands = PlayerTargetCommands.load(file.toFile());
        assertEquals(Mode.EXECUTE, commands.match("/tpa").mode());
        assertEquals(Mode.EXECUTE, commands.match("/trade").mode());
        assertEquals(Mode.MESSAGE, commands.match("/msg").mode());
        assertEquals(Mode.MONEY, commands.match("/pay").mode());
        assertEquals(Mode.POINTS, commands.match("/points pay").mode());
        assertEquals(Mode.POINTS, commands.match("/gift send").mode());
        assertEquals("trade Alex", commands.match("/trade").commandFor("Alex", null));
        assertEquals("msg Alex Hello there", commands.match("/msg").commandFor("Alex", "Hello there"));
        assertEquals("points pay Alex 5", commands.match("/points pay").commandFor("Alex", "5"));
    }

    @Test
    void validatesFormArgumentsBeforeRunningTheOriginalCommand() {
        assertEquals("Hello there", Mode.MESSAGE.argument(" Hello there "));
        assertNull(Mode.MESSAGE.argument("  "));
        assertNull(Mode.MESSAGE.argument("hello\n/pay Alice 100"));
        assertNull(Mode.MESSAGE.argument("x".repeat(257)));
        assertEquals("0.75", Mode.MONEY.argument(".75"));
        assertNull(Mode.MONEY.argument("0"));
        assertNull(Mode.MONEY.argument("-5"));
        assertNull(Mode.MONEY.argument("2e3"));
        assertEquals("5", Mode.POINTS.argument(" 005 "));
        assertNull(Mode.POINTS.argument("5.5"));
        assertNull(Mode.POINTS.argument("2147483648"));
    }
}
