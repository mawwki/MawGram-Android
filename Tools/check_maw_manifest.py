"""Check app manifests or a packaged Full release via --manifest path/to/AndroidManifest.xml."""
import argparse
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

MODULE = Path(__file__).resolve().parents[1] / "TMessagesProj"
ANDROID = "{http://schemas.android.com/apk/res/android}"
MESSENGER = "org.telegram.messenger."
UI = "org.telegram.ui."
PERMISSION = "android.permission."
# Launchers (including pre-26 pinned shortcuts), external links, share and widget hosts
# cannot hold app-specific permissions. Media and car hosts validate the caller on bind.
PUBLIC = {
    UI + "LaunchActivity", UI + "ShareActivity", UI + "ExternalActionActivity",
    UI + "ChatsWidgetConfigActivity", UI + "ContactsWidgetConfigActivity",
    MESSENGER + "OpenChatReceiver", MESSENGER + "OpenAttachedMenuBotReceiver",
    MESSENGER + "MusicBrowserService", MESSENGER + "car.TelegramCarAppService",
    MESSENGER + "WearAuthListenerService",  # Bound by Google Play services.
}
REQUIRED = {
    UI + "CallsActivity": PERMISSION + "CALL_PHONE",
    MESSENGER + "AuthenticatorService": PERMISSION + "ACCOUNT_MANAGER",
    MESSENGER + "SmsReceiver": "com.google.android.gms.auth.api.phone.permission.SEND",
    MESSENGER + "voip.TelegramConnectionService": PERMISSION + "BIND_TELECOM_CONNECTION_SERVICE",
    MESSENGER + "RefererReceiver": PERMISSION + "INSTALL_PACKAGES",
}
MANIFEST = None


class ManifestPolicy(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        paths = [MANIFEST] if MANIFEST else [
            MODULE / folder / "AndroidManifest.xml"
            for folder in ("src/main", "src/full", "config/release")
        ]
        cls.attributes = {}
        cls.components = {}
        for path in paths:
            app = ET.parse(path).find("application")
            cls.attributes.update(app.attrib)
            for element in app:
                if element.tag not in ("activity", "activity-alias", "service", "receiver", "provider"):
                    continue
                name = element.get(ANDROID + "name")
                if name.startswith("."):
                    name = MESSENGER + name[1:]
                cls.components[name] = element

    def test_backup_and_debug_off(self):
        self.assertEqual(self.attributes.get(ANDROID + "allowBackup"), "false")
        self.assertEqual(self.attributes.get(ANDROID + "debuggable", "false"), "false")
        self.assertNotIn(ANDROID + "backupAgent", self.attributes)
        self.assertNotEqual(self.attributes.get(ANDROID + "restoreAnyVersion"), "true")

    def test_only_exact_loopback_hosts_allow_cleartext(self):
        self.assertEqual(self.attributes.get(ANDROID + "usesCleartextTraffic"), "false")
        ref = self.attributes.get(ANDROID + "networkSecurityConfig", "")
        self.assertTrue(ref.startswith("@xml/"))
        policy = ET.parse(MODULE / "src/main/res" / (ref[1:] + ".xml"))
        self.assertEqual(policy.find("base-config").get("cleartextTrafficPermitted"), "false")
        exceptions = set()
        for config in policy.iter("domain-config"):
            if config.get("cleartextTrafficPermitted") == "true":
                for domain in config.iter("domain"):
                    self.assertEqual(domain.get("includeSubdomains", "false"), "false")
                    exceptions.add(domain.text.strip())
        self.assertEqual(exceptions, {"127.0.0.1", "localhost"})

    def test_exported_components(self):
        exported = {}
        for name, component in self.components.items():
            if component.get(ANDROID + "exported") != "true":
                continue
            if component.tag == "activity-alias" and name not in REQUIRED:
                self.assertEqual(component.get(ANDROID + "targetActivity"), UI + "LaunchActivity")
                self.assertEqual({a.get(ANDROID + "name") for a in component.findall("intent-filter/action")},
                                 {"android.intent.action.MAIN"})
                continue
            exported[name] = component.get(ANDROID + "permission")
        self.assertEqual({name for name, permission in exported.items() if not permission}, PUBLIC)
        for name, permission in REQUIRED.items():
            self.assertEqual(exported.get(name), permission, name)

    def test_public_links_and_sharing(self):
        launch = self.components[UI + "LaunchActivity"]
        actions = {a.get(ANDROID + "name") for a in launch.findall("intent-filter/action")}
        self.assertTrue({"android.intent.action." + a for a in ("SEND", "SEND_MULTIPLE", "VIEW")} <= actions)
        schemes = {d.get(ANDROID + "scheme") for d in launch.findall("intent-filter/data")}
        self.assertTrue({"tg", "http", "https"} <= schemes)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path)
    MANIFEST = parser.parse_args().manifest
    unittest.main(argv=["check_maw_manifest"], verbosity=2)
