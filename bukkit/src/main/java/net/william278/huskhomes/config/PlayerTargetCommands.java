package net.william278.huskhomes.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class PlayerTargetCommands {
    private static final Pattern COMMAND = Pattern.compile("[a-z0-9_-]+(?::[a-z0-9_-]+)?(?: [a-z0-9_-]+)*");
    private static final Pattern WORD_GAP = Pattern.compile("\s+");

    private final Map<String, Entry> entries;

    private PlayerTargetCommands(Map<String, Entry> entries) {
        this.entries = Map.copyOf(entries);
    }

    public static PlayerTargetCommands empty() {
        return new PlayerTargetCommands(Map.of());
    }

    public static PlayerTargetCommands load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return read(yaml);
    }

    static PlayerTargetCommands read(ConfigurationSection yaml) {
        ConfigurationSection commands = yaml.getConfigurationSection("commands");
        if (commands == null) {
            throw new IllegalArgumentException("commands.yml must contain a commands section.");
        }
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String key : commands.getKeys(false)) {
            String command = normalize(key.startsWith("/") ? key.substring(1) : key);
            if (!COMMAND.matcher(command).matches()) {
                throw new IllegalArgumentException("Invalid player-target command: " + key);
            }
            ConfigurationSection options = commands.getConfigurationSection(key);
            if (options == null) {
                throw new IllegalArgumentException("Expected a settings section for /" + command);
            }
            if ((options.contains("enabled") && !options.isBoolean("enabled"))
                    || (options.contains("append-space") && !options.isBoolean("append-space"))) {
                throw new IllegalArgumentException("Expected boolean options for /" + command);
            }
            if (!options.getBoolean("enabled", true)) {
                continue;
            }
            if (options.contains("title") && !options.isString("title")) {
                throw new IllegalArgumentException("Expected a text title for /" + command);
            }
            String title = options.getString("title", "/" + command).strip();
            Mode mode = Mode.forCommand(command);
            if (options.contains("mode")) {
                if (!options.isString("mode")) {
                    throw new IllegalArgumentException("Expected a text mode for /" + command);
                }
                try {
                    mode = Mode.valueOf(options.getString("mode").strip().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("Invalid mode for /" + command, exception);
                }
            }
            Entry entry = new Entry(command, title.isEmpty() ? "/" + command : title,
                    options.getBoolean("append-space", true) ? " " : "", mode);
            if (entries.putIfAbsent(command, entry) != null) {
                throw new IllegalArgumentException("Duplicate player-target command: /" + command);
            }
        }
        return new PlayerTargetCommands(entries);
    }

    public Entry match(String message) {
        if (!message.startsWith("/")) {
            return null;
        }
        return entries.get(normalize(message.substring(1)));
    }

    private static String normalize(String command) {
        return WORD_GAP.matcher(command.strip().toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    public enum Mode {
        EXECUTE, MESSAGE, MONEY, POINTS, SUGGEST;

        private static final Pattern DECIMAL = Pattern.compile("(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)");
        private static final Pattern INTEGER = Pattern.compile("[0-9]+");

        static Mode forCommand(String command) {
            return switch (command) {
                case "tpa", "trade" -> EXECUTE;
                case "msg" -> MESSAGE;
                case "pay" -> MONEY;
                case "points pay" -> POINTS;
                default -> SUGGEST;
            };
        }

        public String argument(String text) {
            if (text == null || text.codePoints().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029)) {
                return null;
            }
            String value = text.strip();
            return switch (this) {
                case MESSAGE -> value.isEmpty() || value.length() > 256 ? null : value;
                case MONEY -> value.length() <= 15 && DECIMAL.matcher(value).matches()
                        && new BigDecimal(value).signum() > 0 ? new BigDecimal(value).toPlainString() : null;
                case POINTS -> value.length() <= 10 && INTEGER.matcher(value).matches()
                        && Long.parseLong(value) > 0 && Long.parseLong(value) <= Integer.MAX_VALUE
                        ? Long.toString(Long.parseLong(value)) : null;
                default -> null;
            };
        }
    }

    public record Entry(String command, String title, String suffix, Mode mode) {
        public String suggestion(String player) {
            return "/" + command + " " + player + suffix;
        }

        public String commandFor(String player, String argument) {
            return command + " " + player + (argument == null ? "" : " " + argument);
        }
    }
}
