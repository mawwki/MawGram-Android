package org.telegram.messenger;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Only immediate children of FileLoader's private media roots can be candidates. */
final class SmartCacheFiles {
    private SmartCacheFiles() {}

    static final class Entry extends SmartCachePolicy.Item {
        final File file;
        final String key;
        final String canonical;
        private final long device, inode, modified, accessed, changed;

        Entry(File file, String canonical, String key, StructStat stat) {
            super(file.getAbsolutePath(), Math.max(stat.st_atime, stat.st_mtime), stat.st_size);
            this.file = file;
            this.canonical = canonical;
            this.key = key;
            device = stat.st_dev;
            inode = stat.st_ino;
            modified = stat.st_mtime;
            accessed = stat.st_atime;
            changed = stat.st_ctime;
        }

        /** Never follow a replacement link, remove a changed file, or count a failed unlink. */
        boolean removeIfUnchanged() {
            try {
                if (!verified || blocked || AutoDeleteMediaTask.usingFilePaths.contains(path)
                        || AutoDeleteMediaTask.usingFilePaths.contains(canonical)
                        || canonicalRoot(file.getParentFile()) == null || !file.getCanonicalPath().equals(canonical)) return false;
                StructStat current = Os.lstat(path);
                return regular(current) && current.st_dev == device && current.st_ino == inode
                        && current.st_mtime == modified && current.st_atime == accessed
                        && current.st_ctime == changed && current.st_size == bytes
                        && file.delete();
            } catch (ErrnoException | IOException | SecurityException changedOrGone) {
                return false;
            }
        }
    }

    static List<File> roots() {
        List<File> directories = new ArrayList<>();
        for (int type : new int[] {FileLoader.MEDIA_DIR_CACHE, FileLoader.MEDIA_DIR_IMAGE,
                FileLoader.MEDIA_DIR_VIDEO, FileLoader.MEDIA_DIR_DOCUMENT}) {
            File dir = FileLoader.checkDirectory(type);
            if (dir == null || directories.contains(dir)) continue;
            if (dir.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_AUDIO))
                    || dir.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_FILES))
                    || dir.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_IMAGE_PUBLIC))
                    || dir.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_VIDEO_PUBLIC))) continue;
            directories.add(dir);
        }
        return directories;
    }

    private static boolean regular(StructStat stat) {
        return OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1;
    }

    private static File canonicalRoot(File dir) throws IOException {
        if (dir == null || !dir.isAbsolute() || !dir.isDirectory()) return null;
        File canonical = dir.getCanonicalFile();
        if (!dir.equals(canonical)) {
            // Android user 0's /data/user/0/<package> may resolve to /data/data/<package>.
            // Trust only the OS-provided app root. No links or ".." beneath it are allowed.
            File data = ApplicationLoader.applicationContext.getDataDir();
            String prefix = data.getAbsolutePath() + File.separator;
            if (!dir.getPath().startsWith(prefix) || !canonical.equals(new File(
                    data.getCanonicalFile(), dir.getPath().substring(prefix.length())))) return null;
        }
        for (File ancestor = dir; ancestor != null; ancestor = ancestor.getParentFile()) {
            String name = ancestor.getName().trim().toLowerCase(Locale.ROOT);
            if (name.equals("audio") || name.endsWith(" audio") || name.equals("music")
                    || name.endsWith(" music") || name.equals("playlists")
                    || name.indexOf('\'') >= 0 || name.indexOf('"') >= 0) return null;
        }
        return canonical;
    }

    static List<Entry> scan(List<File> roots, Runnable check) throws IOException {
        List<Entry> files = new ArrayList<>();
        Set<File> seen = new HashSet<>();
        for (File root : roots) {
            File canonical = canonicalRoot(root);
            if (canonical == null || !seen.add(canonical)) continue;
            String[] names = root.list();
            if (names == null) continue;
            int i = 0;
            for (String name : names) {
                if ((i++ & 63) == 0) check.run();
                String key = SmartCachePolicy.key(name);
                if (key == null || SmartCachePolicy.audioName(name)) continue;
                File file = new File(root, name);
                String resolved = new File(canonical, name).getPath();
                if (AutoDeleteMediaTask.usingFilePaths.contains(file.getAbsolutePath())
                        || AutoDeleteMediaTask.usingFilePaths.contains(resolved)) continue;
                try {
                    StructStat stat = Os.lstat(file.getAbsolutePath());
                    if (regular(stat)) files.add(new Entry(file, resolved, key, stat));
                } catch (ErrnoException missing) {
                    // Files that disappeared or cannot be inspected are never considered.
                }
            }
        }
        return files;
    }
}
