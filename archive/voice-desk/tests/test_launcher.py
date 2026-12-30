"""Run the POSIX launcher against tiny stand-in browser executables. No real desktop is changed."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class LinuxLauncher(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="Voice Desk test ")
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name).resolve()/"Test Screen"
        self.root.mkdir()
        project=Path(__file__).resolve().parents[1]
        shutil.copy2(project/"voice-desk",self.root/"voice-desk")
        shutil.copytree(project/"web",self.root/"web")
        self.env={"HOME":tmp.name,"XDG_DATA_HOME":str(self.root/"data"),"DISPLAY":":fixture",
                  "PATH":f"{self.root}:/usr/bin:/bin"}
        for name in ["chromium","firefox-esr","id"]:
            code="echo 1000" if name=="id" else 'printf "%s\\n" "$@"'
            with os.fdopen(os.open(self.root/name, os.O_CREAT|os.O_WRONLY|os.O_EXCL,0o700),"w") as f:
                f.write("#!/bin/sh\n"+code+"\n")

    def launch(self,*args,success=True):
        out=subprocess.run(["/bin/sh",str(self.root/"voice-desk"),*args],env=self.env,
                           text=True,capture_output=True,timeout=4)
        self.assertEqual(out.returncode==0,success,out.stderr+out.stdout)
        return out.stdout if success else out.stderr

    def test_support_and_readonly_check(self):
        self.assertIn("Session: X11",self.launch("--check"))
        self.env["WAYLAND_DISPLAY"]="wayland-fixture"
        self.assertIn("Session: Wayland",self.launch("--check"))
        self.assertFalse((self.root/"data").exists())
        self.env.pop("DISPLAY")
        self.env.pop("WAYLAND_DISPLAY")
        self.assertIn("graphical",self.launch("--check",success=False))

    def test_local_launch(self):
        lines=self.launch("--desktop","--browser","chromium").splitlines()
        self.assertIn("--window-size=960,480",lines)
        self.assertEqual(lines[-1],"--app="+(self.root/"web/index.html").as_uri())
        self.assertNotIn("--no-sandbox",lines)
        self.assertTrue((self.root/"data/voice-desk/chromium").is_dir())

    def test_both_kiosk_browsers(self):
        address="https://desk.example.com:8765"
        for name,flag in [("chromium","--kiosk"),("firefox-esr","-kiosk")]:
            lines=self.launch("--browser",name,"--url",address,"--kiosk").splitlines()
            self.assertEqual(lines[-2:],[flag,address])
            self.assertFalse(any("ignore-certificate" in a for a in lines))
        self.assertTrue((self.root/"data/voice-desk/firefox").is_dir())

    def test_unsafe_inputs_and_shortcut(self):
        for url in ["http://bad", "file:///home", "https://user@example.net",
                    "https://desk.example.com/?code=1","https://x:65536",
                    "https://x\n--bad","https://x;echo","https://x/secret","https://-bad"]:
            self.launch("--url",url,success=False)
        self.launch("--browser","2025",success=False)
        output=self.launch("--desktop-entry","--kiosk","--url","https://desk.example.com:8765")
        self.assertIn('[Desktop Entry]',output)
        self.assertIn(f'Exec=/bin/sh "{self.root}/voice-desk" --kiosk --url "https://desk.example.com:8765"',output)
        self.assertFalse((self.root/"data").exists())


if __name__=="__main__":
    unittest.main()
