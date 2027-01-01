package org.telegram.messenger;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.system.Os;
import android.util.LongSparseArray;

import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Instrumentation only. Separate, private, disposable databases, no production accounts or paths. */
public final class SmartChecks {
    private static void require(boolean value, String condition) {
        if (!value) throw new AssertionError(condition);
    }

    private static String encode(TLObject object) {
        SerializedData out = new SerializedData();
        try {
            object.serializeToStream(out);
            StringBuilder bytes = new StringBuilder("X'");
            for (byte next : out.toByteArray()) {
                bytes.append(Character.forDigit((next >> 4) & 15, 16));
                bytes.append(Character.forDigit(next & 15, 16));
            }
            return bytes.append("'").toString();
        } finally { out.cleanup(); }
    }

    private static TLRPC.TL_document document(int id, int kind) {
        TLRPC.TL_document doc = new TLRPC.TL_document();
        doc.id = id;
        doc.file_reference = new byte[0];
        doc.dc_id = 2;
        doc.mime_type = kind == 3 ? "audio/flac" : "application/octet-stream";
        doc.size = 128;
        if (kind == 1 || kind == 2) {
            TLRPC.TL_documentAttributeAudio attr = new TLRPC.TL_documentAttributeAudio();
            attr.voice = kind == 2;
            doc.attributes.add(attr);
        }
        if (kind == 4) {
            TLRPC.TL_documentAttributeFilename attr = new TLRPC.TL_documentAttributeFilename();
            attr.file_name = "Track.MP3";
            doc.attributes.add(attr);
        }
        return doc;
    }

    private static TLRPC.TL_message message(long dialog, int mid, int id, int kind) {
        TLRPC.TL_message msg = new TLRPC.TL_message();
        msg.id = mid;
        msg.flags = 1 << 9;
        msg.message = "";
        if (dialog > 0) {
            msg.peer_id = new TLRPC.TL_peerUser();
            msg.peer_id.user_id = dialog;
        } else {
            msg.peer_id = new TLRPC.TL_peerChannel();
            msg.peer_id.channel_id = -dialog;
        }
        msg.media = new TLRPC.TL_messageMediaDocument();
        msg.media.flags = 1;
        msg.media.document = document(id, kind);
        return msg;
    }

    private static TLRPC.TL_photo photo(int id) {
        TLRPC.TL_photo photo = new TLRPC.TL_photo();
        photo.id = id;
        photo.file_reference = new byte[0];
        photo.dc_id = 2;
        TLRPC.TL_photoSize size = new TLRPC.TL_photoSize();
        size.type = "m";
        size.w = size.h = 256;
        size.size = 128;
        photo.sizes.add(size);
        return photo;
    }

    private static void sql(SQLiteDatabase db, String query) throws Exception {
        db.executeFast(query).stepThis().dispose();
    }

    private static final class Store {
        final SQLiteDatabase paths, messages;
        final DispatchQueue2 fileQueue = new DispatchQueue2("fixture-files");
        final DispatchQueue2 storageQueue = new DispatchQueue2("fixture-messages");
        final LongSparseArray<CacheByChatsController.KeepMediaException> keep = new LongSparseArray<>();
        final long self;
        Store(File root, int user) throws Exception {
            self = user;
            paths = new SQLiteDatabase(new File(root, user + "-paths.db").getAbsolutePath());
            messages = new SQLiteDatabase(new File(root, user + "-messages.db").getAbsolutePath());
            sql(paths, "CREATE TABLE paths_by_dialog_id(path TEXT PRIMARY KEY,dialog_id INTEGER,message_id INTEGER,message_type INTEGER)");
            sql(paths, "CREATE TABLE paths(document_id INTEGER,dc_id INTEGER,type INTEGER,path TEXT,flags INTEGER,PRIMARY KEY(document_id,dc_id,type))");
            for (String table : new String[]{"messages_v2","messages_topics","scheduled_messages_v2","chat_pinned_v2"})
                sql(messages,"CREATE TABLE " + table + "(uid INTEGER,mid INTEGER,data BLOB,replydata BLOB)");
            for (String table : new String[]{"media_v4","media_topics"})
                sql(messages, "CREATE TABLE " + table + "(uid INTEGER,mid INTEGER,type INTEGER,data BLOB)");
            sql(messages,"CREATE TABLE user_settings(uid INTEGER PRIMARY KEY,info BLOB)");
            sql(messages,"CREATE TABLE dialog_photos(uid INTEGER,data BLOB)");
            sql(messages,"CREATE TABLE chats(uid INTEGER PRIMARY KEY,data BLOB)");
        }
        void owner(File file, long dialog, int mid, int type) throws Exception {
            sql(paths, "INSERT OR REPLACE INTO paths_by_dialog_id VALUES('" + file.getAbsolutePath().replace("'","''")
                    + "'," + dialog + "," + mid + "," + type + ")");
        }
        void add(String table, long dialog, int mid, TLRPC.TL_message msg) throws Exception {
            sql(messages,"INSERT INTO " + table + "(uid,mid,data) VALUES(" + dialog + "," + mid + "," + encode(msg) + ")");
        }
        SmartCacheIndex.Account account() {
            return new SmartCacheIndex.Account(self, new SmartCacheSource(fileQueue,()->paths),
                    new SmartCacheSource(storageQueue,()->messages), keep, new int[]{-1, -1, -1});
        }
        void close() {
            storageQueue.recycle();
            fileQueue.recycle();
            paths.close();
            messages.close();
        }
    }

    static File file(File root,String name) throws Exception {
        File file = new File(root,name);
        require(file.createNewFile(), "unique fixture");
        try(FileOutputStream out = new FileOutputStream(file)) { out.write(new byte[128]); }
        return file;
    }

    private static void removeFixture(File dir) {
        File[] children = dir.listFiles();
        if (children != null) for (File item : children) {
            if (!java.nio.file.Files.isSymbolicLink(item.toPath()) && item.isDirectory()) removeFixture(item);
            else item.delete();
        }
        dir.delete();
    }

    private static void beforeDelete(File base, Bundle result) throws Exception {
        File dir=new File(base,"last-check");
        require(dir.mkdir(),"separate file-state sandbox");
        File original=file(dir,"2_70001.mp4");
        android.system.StructStat info=Os.lstat(original.getPath());
        java.lang.reflect.Method regular=SmartCacheFiles.class.getDeclaredMethod("regular",android.system.StructStat.class);
        regular.setAccessible(true);
        require(Boolean.TRUE.equals(regular.invoke(null,info)),"regular file accepted");
        android.system.StructStat twoLinks=new android.system.StructStat(info.st_dev,info.st_ino,info.st_mode,2,
                info.st_uid,info.st_gid,info.st_rdev,info.st_size,info.st_atime,info.st_mtime,info.st_ctime,
                info.st_blksize,info.st_blocks);
        require(!Boolean.TRUE.equals(regular.invoke(null,twoLinks)),"st_nlink of two is rejected");
        List<SmartCacheFiles.Entry> scanned=SmartCacheFiles.scan(Collections.singletonList(dir),()->{});
        require(scanned.size()==1,"one file for pre-delete revalidation");
        SmartCacheFiles.Entry entry=scanned.get(0);
        require(!entry.removeIfUnchanged() && original.exists(),"no ownership proof");
        entry.verified=true;
        entry.blocked=true;
        require(!entry.removeIfUnchanged() && original.exists(),"blocked even after matching");
        entry.blocked=false;
        AutoDeleteMediaTask.lockFile(original.getCanonicalFile());
        try {
            require(!entry.removeIfUnchanged() && original.exists(),"locked after listing via canonical alias");
        } finally {
            AutoDeleteMediaTask.unlockFile(original.getCanonicalFile());
        }
        File backup=new File(dir,"protected.original");
        Os.rename(original.getPath(),backup.getPath());
        File replacement=file(dir,original.getName());
        require(Os.lstat(replacement.getPath()).st_ino!=info.st_ino && replacement.length()==info.st_size,
                "different inode under the original name");
        require(!entry.removeIfUnchanged() && replacement.exists(),"same-sized replacement never deleted");
        File other=new File(dir,"protected.replacement");
        Os.rename(replacement.getPath(),other.getPath());
        Os.symlink(backup.getPath(),original.getPath());
        require(!entry.removeIfUnchanged() && java.nio.file.Files.isSymbolicLink(original.toPath())
                && backup.exists() && other.exists(),"symlink substituted after scan");
        result.putString("revalidate","unverified, blocked, late lock via alias, same-sized replacement and swapped symlink left intact. Synthetic st_nlink=2 rejected by the real stat filter");
    }

    public static void run(Context context, Bundle result) throws Exception {
        require(Looper.myLooper() != Looper.getMainLooper(), "must run on worker");
        File base = new File(context.getCacheDir(),"synthetic-smartcache-" + System.nanoTime());
        require(base.mkdir(), "fresh private test directory");
        File media = new File(base, "media");
        File audio = new File(base, "Telegram Audio");
        File music = new File(base, "exteraGram Audio");
        require(media.mkdir() && music.mkdir() && audio.mkdir(), "media roots");
        Store a = new Store(base, 111);
        Store b = new Store(base, 222);
        try {
            beforeDelete(base,result);
            Set<String> removable = new HashSet<>();
            List<File> fixtures = new ArrayList<>();
            File linkedDir=new File(base,"linked");
            Os.symlink(media.getAbsolutePath(),linkedDir.getAbsolutePath());
            List<File> roots = Arrays.asList(linkedDir,media,media.getCanonicalFile(),audio,music);
            require(SmartCacheFiles.scan(Collections.singletonList(linkedDir),()->{}).isEmpty(),"reject linked media directory");
            SmartCacheMedia local = new SmartCacheMedia();
            for (int i = 1; i <= 104; i++) {
                int id = 9000 + i;
                int kind = i >= 6 && i <= 9 ? i - 5 : 0;
                String ext = i == 2 || i == 6 ? ".temp" : i == 3 ? ".part" : i == 4 ? "_64.pt" : i == 5 ? ".tgs" : ".mp4";
                File file = file(media, "2_" + id + ext);
                fixtures.add(file);
                long dialog = i == 10 ? a.self : i == 11 ? -555 : i % 2 == 0 ? -333 : 444;
                if (i != 12) a.owner(i == 33 ? file.getCanonicalFile() : file, dialog, i, i == 13 ? MessageObject.TYPE_MUSIC : MessageObject.TYPE_VIDEO);
                if (i != 14) a.add(i == 32 ? "messages_topics" : "messages_v2", dialog, i,
                        message(dialog, i, i == 15 ? 31111 : id, kind));
                if (i == 11) a.keep.put(dialog,new CacheByChatsController.KeepMediaException(dialog,2));
                if (i == 16) b.owner(file,b.self,i,0);
                if (i == 17) sql(b.paths,"INSERT INTO paths VALUES("+id+",2,3,'"+file.getAbsolutePath()+"',1)");
                if (i == 18) b.add("messages_v2",b.self,400,message(b.self,400,id,0));
                if (i == 19) b.add("messages_topics",b.self,401,message(b.self,401,id,0));
                if (i == 20) b.add("scheduled_messages_v2",b.self,402,message(b.self,402,id,0));
                if (i == 21) b.add("chat_pinned_v2",b.self,403,message(b.self,403,id,0));
                if (i == 22) sql(b.messages,"INSERT INTO media_v4 VALUES(-777,404,4,"+encode(message(-777,404,id,0))+")");
                if (i == 23) sql(b.messages,"INSERT INTO media_topics VALUES("+b.self+",405,0,"+encode(message(b.self,405,id,0))+")");
                if (i == 24) local.documents.add((long)id);
                if (i == 25) local.document(document(id,0));
                if (i == 26) b.owner(new File(audio, "2_" + id + ".mp3"),777,408,MessageObject.TYPE_MUSIC);
                if (i == 27) sql(b.paths,"INSERT INTO paths VALUES("+id+",2,1,'"+file.getAbsolutePath()+"',0)");
                if (i == 28) b.owner(file.getCanonicalFile(),-999,999,0);
                if (i == 29) AutoDeleteMediaTask.lockFile(file);
                if (i == 30) {
                    try {
                        Os.link(file.getAbsolutePath(),new File(base, "second-link").getAbsolutePath());
                        result.putString("hardlink","hard link excluded by st_nlink");
                    } catch (android.system.ErrnoException denied) {
                        if (denied.errno != android.system.OsConstants.EACCES && denied.errno != android.system.OsConstants.EPERM) throw denied;
                        result.putString("hardlink","system rejected hard-link creation. A locked file replaces this fixture");
                        AutoDeleteMediaTask.lockFile(file);
                    }
                }
                if (i <= 5 || i >= 32) removable.add(file.getName());
            }
            ArrayList<File> extraProtected = new ArrayList<>();
            for(int i=0; i<6; i++) {
                int id=32001+i;
                File copy=file(media,"2_"+id+".mp4");
                extraProtected.add(copy);
                a.owner(copy,654,600+i,MessageObject.TYPE_VIDEO);
                a.add("messages_v2",654,600+i,message(654,600+i,id,0));
                if(i==0) sql(b.paths,"INSERT INTO paths VALUES("+id+",2,2,'"+copy.getAbsolutePath()+"',NULL)");
                if(i==1) sql(b.paths,"INSERT INTO paths_by_dialog_id VALUES('"+copy.getAbsolutePath()+"',654,601,NULL)");
                if(i==2) sql(b.messages,"INSERT INTO messages_v2 VALUES(222,600,"+encode(message(222,600,5555,0))+","+encode(message(777,860,id,0))+")");
                if(i==3) {
                    TLRPC.TL_message rich=message(222,601,5556,0);
                    rich.rich_message=new org.telegram.tgnet.tl.TL_iv.RichMessage();
                    rich.rich_message.documents.add(document(id,0));
                    SmartCacheMedia nested=new SmartCacheMedia();
                    nested.message(rich,true);
                    require(nested.documents.contains((long)id),"rich message document recognized");
                    local.message(rich,true);
                }
                if(i==4) {
                    SmartCacheMedia.Playback playback=new SmartCacheMedia.Playback();
                    playback.saved.add(document(id,0));
                    playback.savedIds.add(322222L);
                    SmartCacheMedia tracks=playback.resolve(()->{});
                    require(tracks.documents.contains(322222L) && tracks.documents.contains((long)id),"playlist snapshot");
                    local.documents.addAll(tracks.documents);
                }
                if(i==5) {
                    SmartCacheMedia nested=new SmartCacheMedia();
                    TLRPC.TL_message album=message(222,602,5557,0);
                    TLRPC.TL_messageExtendedMedia part=new TLRPC.TL_messageExtendedMedia();
                    part.media=message(222,603,id,0).media;
                    album.media.extended_media.add(part);
                    nested.message(album,true);
                    require(nested.documents.contains((long)id),"nested document recognized");
                    local.message(album,true);
                }
            }
            File validAvatar = file(media,"6000_s.jpg");
            sql(a.messages, "INSERT INTO dialog_photos VALUES(-333," + encode(photo(6000)) + ")");
            removable.add(validAvatar.getName());
            File savedAvatar = file(media,"6001_b.jpg");
            sql(a.messages, "INSERT INTO dialog_photos VALUES(-333," + encode(photo(6001)) + ")");
            TLRPC.TL_message saved = message(b.self,406,1,0);
            saved.media = new TLRPC.TL_messageMediaPhoto();
            saved.media.flags = 1;
            saved.media.photo = photo(6001);
            b.add("messages_v2",b.self,406,saved);
            File symlink = new File(media,"2_15555.mp4");
            Os.symlink(savedAvatar.getAbsolutePath(),symlink.getAbsolutePath());
            File voice = file(media,"2_16666.ogg");
            File track = file(media,"2_16667.MP3.temp");
            File audioFile = file(audio,"2_16668.mp4");
            File musicFile = file(music,"2_16669.temp");
            file(media,"untouched.txt");
            Runnable background = () -> require(Looper.myLooper()!=Looper.getMainLooper(), "file check on UI thread");
            for (boolean reverse : new boolean[]{false,true}) {
                List<SmartCacheFiles.Entry> entries = SmartCacheFiles.scan(roots,background);
                if (entries.isEmpty()) throw new AssertionError("empty scan " + media + " -> " + media.getCanonicalFile()
                        + " links " + Os.lstat(fixtures.get(0).getAbsolutePath()).st_nlink
                        + " key " + SmartCachePolicy.key(fixtures.get(0).getName()));
                List<SmartCacheIndex.Account> accounts = Arrays.asList(a.account(),b.account());
                if (reverse) Collections.reverse(accounts);
                SmartCacheIndex index = new SmartCacheIndex(accounts,local,background);
                index.verify(entries);
                Set<String> eligible = new HashSet<>();
                for (SmartCacheFiles.Entry entry:entries) if (entry.verified && !entry.blocked)
                    eligible.add(entry.file.getName());
                Set<String> expected = new HashSet<>(removable);
                expected.add(fixtures.get(30).getName());
                Set<String> missing = new HashSet<>(expected), extra = new HashSet<>(eligible);
                missing.removeAll(eligible);
                extra.removeAll(expected);
                require(eligible.equals(expected), "order "+reverse+" scan "+entries.size()+" verified "+entries.stream().filter(x->x.verified).count()
                        +" blocked "+entries.stream().filter(x->x.blocked).count()+" extra "+extra+" missing "+missing);
                if (!reverse) {
                    sql(b.messages,"INSERT INTO chat_pinned_v2 VALUES(222,555,NULL,NULL)");
                    boolean aborted = false;
                    try { index.checkpoint(); } catch (Exception changed) { aborted=true; }
                    require(aborted,"database change stops cleanup");
                    continue;
                }
                try(FileOutputStream out = new FileOutputStream(fixtures.get(30),true)) { out.write(1); }
                long freed = SmartCachePolicy.clean(entries, System.currentTimeMillis()/1000 + 8*86400,3,1024*1024,
                        item -> ((SmartCacheFiles.Entry)item).removeIfUnchanged());
                require(freed == removable.size()*128L, "reported bytes " + freed);
                for (File file:fixtures) require(file.exists()!=removable.contains(file.getName()),"wrong result " + file.getName());
                require(!validAvatar.exists() && savedAvatar.exists() && voice.exists() && track.exists() && audioFile.exists()
                        && musicFile.exists() && symlink.exists(), "audio/links/avatar protection");
                for(File keep:extraProtected) require(keep.exists(),"extended protection "+keep.getName());
                result.putString("exclusions","aliases, symlinked root, NULL metadata, replies, rich messages, nested paid media, playlist snapshot");
                result.putString("disk","2 account orders, 110 transfers, "+removable.size()+" verified files removed, "+freed+" bytes. Shared Saved Messages, media, voice, playlists, audio, links, local and changed files preserved");
            }
            sql(b.messages,"INSERT INTO messages_v2 VALUES(222,999,X'00000000',NULL)");
            boolean rejected=false;
            try {
                new SmartCacheIndex(Arrays.asList(a.account(),b.account()),new SmartCacheMedia(),background)
                        .verify(SmartCacheFiles.scan(roots,background));
            } catch (Exception badRecord) { rejected=true; }
            require(rejected,"corrupt data must prevent deletion");
            require(savedAvatar.exists(),"preserve protected avatar after failure");
            result.putString("consistency","database mutation and corrupt Saved Messages data both stop deletion");
        } finally {
            AutoDeleteMediaTask.unlockFile(new File(media,"2_9029.mp4"));
            AutoDeleteMediaTask.unlockFile(new File(media,"2_9030.mp4"));
            a.close();
            b.close();
            removeFixture(base);
        }
    }


    private static <T> T queued(DispatchQueue2 queue,java.util.concurrent.Callable<T> work) throws Exception {
        java.util.concurrent.FutureTask<T> task=new java.util.concurrent.FutureTask<>(work);
        require(queue.postRunnable(task),"queue closed");
        return task.get(25,java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void automation(boolean enabled) throws Exception {
        java.util.concurrent.FutureTask<Void> task=new java.util.concurrent.FutureTask<>(()->{
            com.exteragram.messenger.maw.MawConfig.setBool("maw_smart_cache_enabled",enabled);
            return null;
        });
        AndroidUtilities.runOnUIThread(task);
        task.get(10,java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void owner(FilePathDatabase db,File file,long who,int mid,int type) {
        FilePathDatabase.FileMeta meta=new FilePathDatabase.FileMeta();
        meta.dialogId=who;
        meta.messageId=mid;
        meta.messageType=type;
        db.saveFileDialogId(file,meta);
    }

    private static void age(File file) throws Exception {
        java.nio.file.attribute.FileTime when=java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()-10L*86400000L);
        java.nio.file.Files.getFileAttributeView(file.toPath(),java.nio.file.attribute.BasicFileAttributeView.class)
                .setTimes(when,when,null);
        require(Os.stat(file.getPath()).st_atime<System.currentTimeMillis()/1000-8*86400,"aged access time");
    }

    private static long[] manual() throws Exception {
        long[] answer={-1,-1,-1};
        java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
        SmartCacheCleaner.cleanNow((bytes,complete)->{
            answer[0]=bytes;
            answer[1]=complete?1:0;
            answer[2]=Looper.getMainLooper()==Looper.myLooper()?1:0;
            done.countDown();
        });
        require(done.await(35,java.util.concurrent.TimeUnit.SECONDS),"manual callback timeout");
        return answer;
    }

    // Isolated, unregistered offline QA AVDs only. Never open a real account.
    public static void scheduler(Context context, Bundle result) throws Exception {
        require(android.provider.Settings.Global.getInt(context.getContentResolver(),
                android.provider.Settings.Global.AIRPLANE_MODE_ON,0)==1,"offline emulator required");
        require(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"),"emulator required");
        for(int i=0; i<UserConfig.MAX_ACCOUNT_COUNT; i++) {
            UserConfig cfg=UserConfig.getInstance(i);
            require(cfg.isConfigLoaded() && !cfg.isClientActivated() && cfg.getClientUserId()==0,"must be a clean test AVD");
        }
        require(Arrays.equals(manual(),new long[]{0,0,1}),"no account prevents unverified delete");
        java.lang.reflect.Field registry=FileLoader.class.getDeclaredField("mediaDirs");
        registry.setAccessible(true);
        android.util.SparseArray<File> before=(android.util.SparseArray<File>)registry.get(null);
        android.util.SparseArray<File> privateRoot=new android.util.SparseArray<>();
        File base=new File(context.getCacheDir(),"smart-schedule-"+System.nanoTime());
        require(base.mkdir(),"new isolated scheduler directory");
        privateRoot.put(FileLoader.MEDIA_DIR_CACHE,base);
        java.lang.reflect.Field identity=UserConfig.class.getDeclaredField("currentUser");
        identity.setAccessible(true);
        int slot=UserConfig.MAX_ACCOUNT_COUNT-2;
        MessagesStorage[] storage={MessagesStorage.getInstance(slot),MessagesStorage.getInstance(slot+1)};
        FilePathDatabase[] paths={FileLoader.getInstance(slot).getFileDatabase(),FileLoader.getInstance(slot+1).getFileDatabase()};
        android.content.SharedPreferences schedule=context.getSharedPreferences("maw_cache_schedule",Context.MODE_PRIVATE);
        String timestamp="last_attempt_ms";
        long old=schedule.getLong(timestamp,-1);
        boolean enabled=com.exteragram.messenger.maw.MawConfig.smartCacheEnabled();
        long[] ids={89007101L,89007102L};
        final long chat=89007709L;
        File[] test=new File[9];
        String where=" WHERE uid IN ("+chat+","+ids[0]+","+ids[1]+") AND mid BETWEEN 28000 AND 28008";
        boolean inserted=false;
        try {
            for (int i=0;i<2;i++) {
                MessagesStorage db=storage[i];
                FilePathDatabase files=paths[i];
                queued(db.getStorageQueue(),()->{
                    require(db.getDatabase()!=null && db.getDatabase().executeInt("SELECT count(*) FROM messages_v2")==0,
                            "empty MessagesStorage required");
                    return null;
                });
                queued(files.getQueue(),()->{
                    files.ensureDatabaseCreated();
                    java.lang.reflect.Field handle=FilePathDatabase.class.getDeclaredField("database");
                    handle.setAccessible(true);
                    SQLiteDatabase pathsDb=(SQLiteDatabase)handle.get(files);
                    require(pathsDb.executeInt("SELECT count(*) FROM paths_by_dialog_id")==0,
                            "empty FilePathDatabase required");
                    return null;
                });
            }
            FileLoader.setMediaDirs(privateRoot);
            require(SmartCacheFiles.roots().equals(Collections.singletonList(base)),"private FileLoader media root");
            inserted=true;
            for(int i=0;i<2;i++) {
                TLRPC.TL_user user=new TLRPC.TL_user();
                user.id=ids[i];
                user.first_name="Fixture";
                user.self=true;
                identity.set(UserConfig.getInstance(slot+i),user);
            }
            for(int i=0;i<test.length;i++) {
                int id=1720100+i, mid=28000+i;
                test[i]=file(base,"2_"+id+(i==1?".temp":".mp4"));
                if(i!=2) age(test[i]);
                long dialog=i==3?ids[0]:chat;
                TLRPC.TL_message msg=message(dialog,mid,id,i==5?1:0);
                queued(storage[0].getStorageQueue(),()->{
                    sql(storage[0].getDatabase(),"INSERT INTO messages_v2(uid,mid,data) VALUES("+dialog+","+mid+","+encode(msg)+")");
                    return null;
                });
                if(i!=6) owner(paths[0],test[i],dialog,mid,i==7?MessageObject.TYPE_MUSIC:MessageObject.TYPE_VIDEO);
                if(i==3 || i==7) owner(paths[0],test[i],chat,mid,MessageObject.TYPE_VIDEO);
                if(i==4) {
                    TLRPC.TL_message saved=message(ids[1],mid,id,0);
                    queued(storage[1].getStorageQueue(),()->{
                        sql(storage[1].getDatabase(),"INSERT INTO messages_v2(uid,mid,data) VALUES("+ids[1]+","+mid+","+encode(saved)+")");
                        return null;
                    });
                }
                if(i==8) AutoDeleteMediaTask.lockFile(test[i]);
            }
            queued(paths[0].getQueue(),()->{
                require(paths[0].getFileDialogId(test[3],new FilePathDatabase.FileMeta()).dialogId==ids[0],"preserve self owner");
                require(paths[0].getFileDialogId(test[7],new FilePathDatabase.FileMeta()).messageType==MessageObject.TYPE_MUSIC,
                        "preserve audio owner");
                return null;
            });
            FilePathDatabase cold=new FilePathDatabase(slot);
            SmartCacheSource source=cold.cleanupSource();
            try {
                source.checkpoint();
                final int[] copied={0};
                source.read("PRAGMA query_only",new Object[]{},row->row.intValue(0),value->copied[0]=value,()->{});
                require(copied[0]==1 && !cold.databaseCreated,"read-only secondary account, no recovery");
            } finally {
                source.release();
                queued(cold.getQueue(),()->null);
                cold.getQueue().recycle();
            }
            result.putString("ownership","actual FilePathDatabase preserved Saved Messages and audio owners on re-download. Cold read-only path verified");
            automation(false);
            long[] callback=manual();
            require(Arrays.equals(callback,new long[]{256,1,1}),"manual expected 256 bytes via UI callback, got "+Arrays.toString(callback));
            require(!test[0].exists() && !test[1].exists(),"ordinary stale copies gone");
            for(int i=2;i<test.length;i++) require(test[i].exists(),"manual protection "+i);
            result.putString("manual","two isolated MessagesStorage databases, disabled automation, exact 256-byte UI result, recent and unknown files, Saved, second account, music and active file protected");
            test[0]=file(base,test[0].getName());
            age(test[0]);
            require(schedule.edit().remove(timestamp).commit(),"reset test clock");
            SmartCacheCleaner.onBackground();
            android.os.SystemClock.sleep(150);
            SmartCacheCleaner.onForeground();
            automation(true);
            SmartCacheCleaner.onBackground();
            android.os.SystemClock.sleep(450);
            SmartCacheCleaner.onForeground();
            android.os.SystemClock.sleep(12400);
            require(!schedule.contains(timestamp) && test[0].exists(),"cancel on foreground");
            SmartCacheCleaner.onBackground();
            final long until=android.os.SystemClock.elapsedRealtime()+27000;
            while(test[0].exists() && android.os.SystemClock.elapsedRealtime()<until) android.os.SystemClock.sleep(125);
            SmartCacheCleaner.onForeground();
            long at=schedule.getLong(timestamp,0);
            require(at>0 && !test[0].exists(),"background pass");
            test[0]=file(base,test[0].getName());
            age(test[0]);
            SmartCacheCleaner.onBackground();
            android.os.SystemClock.sleep(13000);
            SmartCacheCleaner.onForeground();
            require(test[0].exists() && at==schedule.getLong(timestamp,0),"second pass suppressed");
            for(int i=2;i<test.length;i++) require(test[i].exists(),"automatic protection "+i);
            result.putString("automatic","foreground cancelled pending work. A 12-second background pass removed stale media only. Re-entry did not run again in the 6-hour window");
        } finally {
            SmartCacheCleaner.onForeground();
            SmartCacheCleaner.invalidateScan();
            FileLoader.setMediaDirs(before);
            for(int i=0;i<2;i++) identity.set(UserConfig.getInstance(slot+i),null);
            if(test[8]!=null) AutoDeleteMediaTask.unlockFile(test[8]);
            if(old<0) schedule.edit().remove(timestamp).commit();
            else schedule.edit().putLong(timestamp,old).commit();
            automation(enabled);
            if(inserted) {
                for(MessagesStorage db:storage) queued(db.getStorageQueue(),()->{
                    sql(db.getDatabase(),"DELETE FROM messages_v2"+where);
                    require(db.getDatabase().executeInt("SELECT count(*) FROM messages_v2"+where)==0,"fixture cleanup");
                    return null;
                });
                for(FilePathDatabase files:paths) queued(files.getQueue(),()->{
                    java.lang.reflect.Field handle=FilePathDatabase.class.getDeclaredField("database");
                    handle.setAccessible(true);
                    SQLiteDatabase db=(SQLiteDatabase)handle.get(files);
                    for (File item:test) if(item!=null)
                        sql(db,"DELETE FROM paths_by_dialog_id WHERE path='"+item.getAbsolutePath().replace("'","''")+"'");
                    return null;
                });
            }
            removeFixture(base);
        }
    }
}
