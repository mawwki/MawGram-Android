"""Mandatory storage and reflection checks shared by both Python plugin loaders."""

import os
import re
import sys
from types import CodeType


_PRIVATE_FILE = re.compile(r"(?:tgnet\.dat|userconfing\.xml|userconfig\d+\.xml)(?:[.-].*)?", re.I)
_PRIVATE_CLASSES = frozenset((
    "org.telegram.messenger.UserConfig", "org.telegram.tgnet.ConnectionsManager",
    "org.telegram.messenger.SharedConfig", "android.content.SharedPreferences",
    "android.app.SharedPreferencesImpl",
))
_ACCOUNT_NAMES = {name.rsplit(".", 1)[1] for name in _PRIVATE_CLASSES}
_ACCOUNT_NAMES.update(("get_user_config", "get_connections_manager", "getUserConfig", "getConnectionsManager"))
_PREFERENCES = frozenset((
    "getSharedPreferences", "getDefaultSharedPreferences", "getPreferences",
    "getMainSettings", "getGlobalMainSettings",
    "getSharedPreferencesPath", "deleteSharedPreferences", "moveSharedPreferencesFrom",
))
_REFLECTION = frozenset(("getDeclaredField", "getDeclaredFields", "getDeclaredMethod", "getDeclaredMethods"))
_DENIED = "Plugin access to private account storage denied"


def _private_name(path: str) -> bool:
    parts = path.split("/")
    return "shared_prefs" in parts or _PRIVATE_FILE.fullmatch(parts[-1]) is not None


def private_path(path) -> bool:
    if path is None or isinstance(path, int):
        return False
    try:
        name = os.fsdecode(path)
        return _private_name(os.path.normpath(name)) or _private_name(os.path.realpath(name))
    except (TypeError, OSError, ValueError):
        return True


def private_class(owner) -> bool:
    return str(owner.getName()).partition("$")[0] in _PRIVATE_CLASSES


def private_lookup(owner, name: str) -> bool:
    return private_class(owner) or name in _PREFERENCES


def private_member(member) -> bool:
    if private_lookup(member.getDeclaringClass(), member.getName()):
        return True
    # A member may be a Field, Method or Constructor.
    if hasattr(member, "getReturnType"):
        return private_class(member.getReturnType())
    if hasattr(member, "getType"):
        return private_class(member.getType())
    return False


def check_code(code: CodeType) -> None:
    """Check direct Java API references before executing a plugin or a nested callback."""
    names = set(code.co_names)
    for const in code.co_consts:
        if isinstance(const, CodeType):
            check_code(const)
        elif isinstance(const, str):
            if _private_name(const):
                raise PermissionError(_DENIED)
            names.add(const.rsplit(".", 1)[-1])
    if names & _PREFERENCES or (names & _ACCOUNT_NAMES and names & _REFLECTION):
        raise PermissionError(_DENIED)


_SINGLE_PATH = frozenset(("open", "os.remove", "os.rmdir", "os.mkdir", "os.listdir", "os.scandir",
                          "os.chmod", "os.truncate", "os.chdir", "os.utime"))
_TWO_PATHS = frozenset(("os.rename", "os.link", "os.symlink"))


def _audit(event, args):
    if event == "exec":
        code = args[0]
        if os.path.abspath(code.co_filename).startswith(sys._maw_plugin_root):
            check_code(code)
    elif event in _SINGLE_PATH:
        if private_path(args[0]):
            raise PermissionError(_DENIED)
    elif event in _TWO_PATHS:
        if private_path(args[0]) or private_path(args[1]):
            raise PermissionError(_DENIED)


def activate(root: str) -> None:
    # CPython cannot remove audit hooks. Reuse the dispatcher across SDK reloads
    # and replace its target so later reloads use the current checks.
    sys._maw_plugin_root = (os.path.abspath(root) + os.sep, os.path.realpath(root) + os.sep)
    first_activation = not hasattr(sys, "_maw_plugin_audit")
    sys._maw_plugin_audit = _audit
    if first_activation:
        sys.addaudithook(lambda event, args: sys._maw_plugin_audit(event, args))
