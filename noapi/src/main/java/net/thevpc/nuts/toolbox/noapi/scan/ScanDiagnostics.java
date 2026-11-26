package net.thevpc.nuts.toolbox.noapi.scan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Collects warnings and errors raised while parsing sources and building the OpenAPI document.
 */
public class ScanDiagnostics {

    public enum Level {
        INFO,
        WARNING,
        ERROR
    }

    public static class Entry {
        private final Level level;
        private final String file;
        private final String message;

        public Entry(Level level, String file, String message) {
            this.level = level;
            this.file = file;
            this.message = message;
        }

        public Level getLevel() {
            return level;
        }

        public String getFile() {
            return file;
        }

        public String getMessage() {
            return message;
        }

        @Override
        public String toString() {
            return level + (file == null ? "" : " [" + file + "]") + ": " + message;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    public void info(String file, String message) {
        entries.add(new Entry(Level.INFO, file, message));
    }

    public void warn(String file, String message) {
        entries.add(new Entry(Level.WARNING, file, message));
    }

    public void error(String file, String message) {
        entries.add(new Entry(Level.ERROR, file, message));
    }

    public List<Entry> entries() {
        return Collections.unmodifiableList(entries);
    }

    public boolean hasErrors() {
        for (Entry e : entries) {
            if (e.getLevel() == Level.ERROR) {
                return true;
            }
        }
        return false;
    }

    public int errorCount() {
        int c = 0;
        for (Entry e : entries) {
            if (e.getLevel() == Level.ERROR) {
                c++;
            }
        }
        return c;
    }

    public int warningCount() {
        int c = 0;
        for (Entry e : entries) {
            if (e.getLevel() == Level.WARNING) {
                c++;
            }
        }
        return c;
    }

    public void printTo(StringBuilder sb) {
        for (Entry e : entries) {
            sb.append(e).append('\n');
        }
    }
}
