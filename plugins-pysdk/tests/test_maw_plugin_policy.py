"""Use only synthetic objects and names in an isolated temporary directory."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import stubs

stubs.install("_sdk_version", "android_utils", "extera_utils.classes", "log_utils")

import file_utils
import hook_utils


class FakeClass:
    def __init__(self, name, parent=None, field_type="java.lang.String"):
        self.name = name
        self.parent = parent
        self.field_type = field_type
        self.accessible = False
        self.value = "fixture"

    def getDeclaringClass(self):
        return self

    def getClass(self):
        return self

    def getName(self):
        return self.name

    def getSuperclass(self):
        return self.parent

    def getDeclaredField(self, name):
        if self.parent:
            raise LookupError("inherited member")
        return self

    def getType(self):
        return FakeClass(self.field_type)

    def getDeclaredMethod(self, name, *params):
        if self.parent:
            raise LookupError("inherited member")
        return self

    def getReturnType(self):
        return self.getType()

    def setAccessible(self, value):
        self.accessible = value

    def get(self, target):
        return self.value

    def set(self, target, value):
        self.value = value


class SessionAccessTests(unittest.TestCase):
    def test_files_reject_private_android_storage_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name in ("tgnet.dat", "account2/tgnet.dat.bak", "userconfing.xml",
                         "userconfig2.xml", "shared_prefs/fixture.xml"):
                with self.subTest(name=name):
                    item = root / name
                    item.parent.mkdir(exist_ok=True)
                    item.write_bytes(b"fixture")
                    self.assertIsNone(file_utils.read_file(str(item)))
                    self.assertIsNone(file_utils.read_file_bytes(item))
                    file_utils.write_file(item, "replace")
                    file_utils.write_file_bytes(item, b"replace")
                    self.assertFalse(file_utils.delete_file(item))
                    self.assertEqual(item.read_bytes(), b"fixture")
            own = root / "plugin_settings.json"
            file_utils.write_file(own, "allowed")
            self.assertEqual(file_utils.read_file(own), "allowed")
            self.assertEqual(file_utils.list_dir(str(root), recursive=True), [str(own)])
            self.assertTrue(file_utils.delete_file(own))

    def test_reflection_checks_declaring_type_and_result(self):
        with patch.multiple(hook_utils, JavaObject=FakeClass, JavaClass=FakeClass):
            for obj in (FakeClass("org.telegram.messenger.UserConfig"),
                        FakeClass("org.telegram.tgnet.ConnectionsManager"),
                        FakeClass("android.content.SharedPreferences"),
                        FakeClass("fixture.Child", FakeClass("org.telegram.messenger.UserConfig")),
                        FakeClass("fixture.View", field_type="android.content.SharedPreferences")):
                with self.subTest(owner=obj.name, field_type=obj.field_type):
                    self.assertIsNone(hook_utils.get_private_field(obj, "sample"))
                    self.assertFalse(hook_utils.set_private_field(obj, "sample", "changed"))
                    self.assertIsNone(hook_utils.get_static_private_field(obj, "sample"))
                    self.assertFalse(hook_utils.set_static_private_field(obj, "sample", "changed"))
                    self.assertIsNone(hook_utils.get_field(obj, "sample"))
                    self.assertIsNone(hook_utils.get_method(obj, "sample"))
                    self.assertFalse(obj.accessible)
            view = FakeClass("fixture.View")
            self.assertIsNone(hook_utils.get_method(view, "getSharedPreferences"))
            self.assertEqual(hook_utils.get_private_field(view, "sample"), "fixture")
            self.assertTrue(hook_utils.set_private_field(view, "sample", "allowed"))
            self.assertEqual(hook_utils.get_static_private_field(view, "sample"), "allowed")
            self.assertTrue(hook_utils.get_method(view, "measure"))

    def test_pre_resolved_members_and_ordinary_plugin_hooks(self):
        import _maw_plugin_policy as policy

        for owner in ("org.telegram.messenger.UserConfig", "org.telegram.tgnet.ConnectionsManager",
                      "android.content.SharedPreferences$Editor"):
            self.assertTrue(policy.private_member(FakeClass(owner)))
        self.assertTrue(policy.private_member(FakeClass("fixture.Context", field_type="android.content.SharedPreferences")))
        self.assertFalse(policy.private_member(FakeClass("fixture.DialogCell")))
        example = stubs.SRC.parent / "examples" / "partial_hooks_demo.plugin"
        policy.check_code(compile(example.read_text(), str(example), "exec"))

    def test_shared_runtime_rejects_direct_access(self):
        # CPython audit hooks live for the interpreter lifetime. Use a child process.
        with tempfile.TemporaryDirectory() as tmp:
            result = subprocess.run([sys.executable, "-B", "-c", """
from pathlib import Path
import importlib
import sys
import _maw_plugin_policy as policy

root = Path(sys.argv[1])
(root / 'fixture_link').symlink_to(root / 'account2' / 'tgnet.dat')
policy.activate(str(root))
importlib.reload(policy)
policy.activate(str(root))
for forbidden in (root / 'tgnet.dat', root / 'shared_prefs' / 'sample.xml', root / 'fixture_link'):
    try:
        forbidden.open('rb')
    except PermissionError:
        pass
    else:
        raise AssertionError('protected path')
for filename in ('probe.py', 'ElyxPlugins/probe/main.py'):
    for expression in ('view.getSharedPreferences', 'UserConfig.getDeclaredField',
                       'ConnectionsManager.getDeclaredFields', '"userconfing.xml"',
                       'MessagesController.getGlobalMainSettings', 'get_user_config().getPreferences'):
        code = compile('def test(): return ' + expression, str(root / filename), 'exec')
        try:
            policy.check_code(code)
        except PermissionError:
            pass
        else:
            raise AssertionError('protected access ' + expression)
        try:
            exec(code, {})
        except PermissionError:
            pass
        else:
            raise AssertionError('module was not checked')
    harmless = compile('def test(): return UserConfig.selectedAccount', str(root / filename), 'exec')
    exec(harmless, {})
    exec(compile('def test(): return view.getDeclaredField', str(root / filename), 'exec'), {})
    exec(compile('def test(): return context.getSharedPreferences', '<trusted sdk>', 'exec'), {})
own = root / 'example.txt'
own.write_text('fixture')
assert own.read_text() == 'fixture'
""", tmp], cwd=stubs.SRC, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()
