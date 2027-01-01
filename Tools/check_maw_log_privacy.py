"""Host checks for logging boundaries. Only synthetic markers enter the JVM fixture."""
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "TMessagesProj/src"
APP = SRC / "main/java/org/telegram/messenger"


def audit_sources():
    problems = []
    files = calls = 0
    for variant in ("main", "full"):
        for package in ("org/telegram", "com/exteragram"):
            for file in (SRC / variant / "java" / package).rglob("*"):
                if file.suffix not in (".kt", ".java"):
                    continue
                # Bundled AOSP support and Odysseus audio parsers have independent logging.
                if file.is_relative_to(APP / "support") or file.is_relative_to(APP / "audioinfo"):
                    continue
                files += 1
                source = file.read_text(encoding="utf-8")
                if file.name == "ProfileActivity.java" and "malformed_database/" in source:
                    problems.append("ProfileActivity includes database files in exported logs")
                lines = source.splitlines()
                for index, line in enumerate(lines, start=1):
                    if line.lstrip().startswith(("//", "*", "/*")):
                        continue
                    if ("Log" not in line and "printStackTrace" not in line and "System." not in line and "LOGS_ENABLED" not in line and file.name not in ("FileLog.java", "ApplicationLoader.java")):
                        continue
                    if re.search(r"\b(?:FileLog|Log|PrivateLog)\s*\.\s*(?:[vdiwe]|wtf|println|fatal)\s*\(", line):
                        calls += 1
                    reason = None
                    if re.search(r"\bLog\s*\.\s*(?:[vdiwe]|wtf|println)\s*\(", line):
                        if (file.name not in ("FileLog.java", "PrivateLog.java")
                                and "if (BuildConfig.DEBUG_VERSION)" not in line
                                and not lines[index - 2].strip().endswith("if (BuildConfig.DEBUG_VERSION) {")):
                            reason = "unfiltered Logcat"
                    if re.search(r"\b(?:FileLog|Log)\.[deiw]\s*\(.*(?:\.future_auth_token|phoneHash|phoneCodeHash|APP_HASH|contactToken|phoneNumber\b|tokenPreview|location\.secret|peer_access_hash)", line):
                        reason = "raw login field"
                    if re.search(r"BuildVars\.LOGS_ENABLED\s*=(?!=)", line) and file.name != "ExteraConfig.kt":
                        reason = "logging preference bypass"
                    if re.search(r"\.printStackTrace\(\s*\)|System\.(out|err)\.print", line):
                        reason = "unfiltered console"
                    if file.name == "FileLog.java" and ("toJson(" in line or "exception.toString(" in line):
                        reason = "serialized payload"
                    if file.name == "ApplicationLoader.java" and "stackTrace.getBytes(" in line:
                        reason = "unfiltered crash report"
                    if reason:
                        problems.append(f"{file.name}:{index} {reason}")
    print(f"{files} source files, {calls} logging call lines, {len(problems)} policy violations")
    if problems:
        raise AssertionError("\n".join(problems))


def exercise_logger(debug):
    # Synchronous queue and in-memory Logcat keep this independent of Android/Gradle.
    fixture = {
        "android.util.Log": """
            public class Log {
                public static final int DEBUG=3, INFO=4, WARN=5, ERROR=6;
                public static StringBuilder output = new StringBuilder();
                public static int println(int p,String tag,String msg) {
                    output.append(tag).append(msg); return 1;
                }
                public static int d(String tag,String msg){return println(DEBUG,tag,msg);}
                public static int e(String tag,String msg){return println(ERROR,tag,msg);}
                public static int e(String tag,String msg,Throwable t){return e(tag,msg+t);}
                public static int w(String tag,String msg){return println(WARN,tag,msg);}
            }
        """,
        "android.os.Debug": "public class Debug { public static void dumpHprofData(String path){} }",
        "android.content.Context": """
            public class Context {
                public java.io.File getExternalFilesDir(String unused){return null;}
                public java.io.File getFilesDir(){return new java.io.File(".");}
            }
        """,
        "org.telegram.messenger.time.FastDateFormat": """
            public class FastDateFormat {
                public static FastDateFormat getInstance(String pattern,java.util.Locale locale) {
                    return new FastDateFormat();
                }
                public String format(long ms){return "date";}
            }
        """,
        "org.telegram.ui.LaunchActivity": "public class LaunchActivity {public static void checkFreeDiscSpaceStatic(int i){} }",
        "org.telegram.tgnet.TLObject": """
            public class TLObject {
                public String token="FIXTURE_PAYLOAD";
                public String toString(){return token;}
            }
        """,
        "org.telegram.tgnet.TLRPC": "public class TLRPC {public static class TL_error extends TLObject {} }",
        "org.telegram.messenger.Exercise": """
            import java.io.*;
            import java.nio.file.*;
            import org.telegram.tgnet.*;
            import android.util.Log;
            class BuildConfig {static final boolean DEBUG_VERSION = BUILD_TYPE;}
            class BuildVars {
                static boolean LOGS_ENABLED=true, DEBUG_PRIVATE_VERSION=false, DEBUG_VERSION=true;
            }
            class DispatchQueue2 {
                DispatchQueue2(String name){}
                boolean postRunnable(Runnable r){r.run(); return true;}
            }
            class ApplicationLoader {
                static android.content.Context applicationContext = new android.content.Context();
                static File getFilesDirFixed(){return applicationContext.getFilesDir();}
            }
            class AndroidUtilities {
                static File getLogsDir(){return new File("logs");}
                static boolean isENOSPC(Throwable e){return false;}
                static String formatFileSize(long size,boolean a,boolean b){return "";}
                static boolean copyFile(File a, File b) throws IOException{return true;}
            }
            class Utilities {static long getDirSize(String path,int i,boolean b){return 0;}}
            class UserConfig {static int selectedAccount;}
            class MessagesStorage {
                static MessagesStorage getInstance(int i){return new MessagesStorage();}
                java.util.ArrayList<File> getDatabaseFiles(){return new java.util.ArrayList<>();}
            }
            public class Exercise {
                public static void main(String[] args) throws Exception {
                    Files.createDirectory(Path.of("logs"));
                    ByteArrayOutputStream errors = new ByteArrayOutputStream();
                    PrintStream original = System.err;
                    System.setErr(new PrintStream(errors));
                    String input = "FIXTURE_SESSION app_hash=FIXTURE_HASH +15555550182 95326 " +
                        "auth_key=FIXTURE_KEY socks5://FIXTURE_PASS@fixture.invalid";
                    Throwable cause = new IllegalArgumentException("FIXTURE_CAUSE");
                    Throwable failure = new IllegalStateException("FIXTURE_EXCEPTION", cause);
                    FileLog.d(input);
                    FileLog.w("FIXTURE_UNLABELLED");
                    FileLog.e(input);
                    FileLog.e(failure);
                    FileLog.e(input, failure);
                    PrivateLog.e(failure);
                    PrivateLog.w(failure);
                    FileLog.fatal(failure, false);
                    BuildVars.DEBUG_PRIVATE_VERSION = true;
                    FileLog.dumpResponseAndRequest(0, new TLObject(), null, new TLRPC.TL_error(),
                            123456789, System.currentTimeMillis(), 123456789);
                    FileLog.dumpUnparsedMessage(new TLObject(), 123456789, 0);
                    Files.createFile(Path.of("logs", "old_net.txt"));
                    Files.createFile(Path.of("logs", "old_mtproto.txt"));
                    Files.createFile(Path.of("logs", "heap.hprof"));
                    Files.createFile(Path.of("logs", "cache4.db"));
                    Files.createFile(Path.of("logs", "logs.zip"));
                    StringBuilder files = new StringBuilder();
                    for (File f : AndroidUtilities.getLogsDir().listFiles()) {
                        files.append(Files.readString(f.toPath()));
                    }
                    System.setErr(original);
                    String all = Log.output.toString() + files + errors;
                    if (all.matches("(?s).*(FIXTURE_|15555550182|95326|123456789|fixture.invalid).*"))
                        throw new AssertionError("private values reached a sink");
                    if (!BuildConfig.DEBUG_VERSION && !all.isEmpty())
                        throw new AssertionError("release log emitted with preference forced on");
                    if (BuildConfig.DEBUG_VERSION) {
                        for (String sink : new String[]{Log.output.toString(), files.toString()}) {
                            if (!sink.contains("IllegalStateException") || !sink.contains("IllegalArgumentException")
                                    || !sink.contains("Exercise.main") || !sink.contains("TLObject"))
                                throw new AssertionError("missing diagnostic context");
                        }
                    }
                    if (!FileLog.getNetworkLogPath().isEmpty() || !FileLog.getTonlibLogPath().isEmpty())
                        throw new AssertionError("unfiltered file sink");
                    File[] export = FileLog.getExportableLogs(AndroidUtilities.getLogsDir());
                    if (export.length != (BuildConfig.DEBUG_VERSION ? 1 : 0)
                            || (export.length > 0 && !Files.readString(export[0].toPath()).contains("Exercise.main")))
                        throw new AssertionError("unsafe log export");
                    BuildVars.LOGS_ENABLED = false;
                    int n = Log.output.length();
                    FileLog.e(failure);
                    if (n != Log.output.length()) throw new AssertionError("logging opt-out ignored");
                    FileLog.cleanupLogs();
                    if (AndroidUtilities.getLogsDir().listFiles().length != 0)
                        throw new AssertionError("opt out cleanup failed");
                    BuildVars.LOGS_ENABLED = true;
                    FileLog.d(input);
                    if (BuildConfig.DEBUG_VERSION != (AndroidUtilities.getLogsDir().listFiles().length == 1))
                        throw new AssertionError("writer was not reopened");
                }
            }
        """.replace("BUILD_TYPE", str(debug).lower()),
    }
    with tempfile.TemporaryDirectory() as directory:
        tmp = Path(directory)
        for name, body in fixture.items():
            package, simple = name.rsplit(".", 1)
            (tmp / f"{simple}.java").write_text(f"package {package};\n{body}")
        sources = [*tmp.glob("*.java"), APP / "FileLog.java", APP / "PrivateLog.java"]
        subprocess.run(["javac", "-d", tmp, *sources], check=True, cwd=tmp)
        subprocess.run(["java", "-cp", tmp, "org.telegram.messenger.Exercise"], check=True, cwd=tmp)
        print(f"{'debug' if debug else 'release'} synthetic sink checks passed")


if __name__ == "__main__":
    audit_sources()
    exercise_logger(debug=True)
    exercise_logger(debug=False)
