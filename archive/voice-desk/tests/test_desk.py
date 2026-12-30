"""Exercise the actual HTTP handler and direct Muse contract on loopback only."""
import contextlib
import http.client
import json
from pathlib import Path
import shutil
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import patch
import uuid

import desk
import engine


@contextlib.contextmanager
def running(state, tls=None):
    with desk.Server(("127.0.0.1", 0), state, "localhost" if tls else None, tls) as server:
        thread = threading.Thread(target=server.serve_forever, args=(0.03,), daemon=True)
        thread.start()
        try:
            yield server
        finally:
            server.shutdown()
            thread.join(3)


def request(server, path, data=None, change=None, context=None):
    host = "localhost" if context else "127.0.0.1"
    if context:
        client = http.client.HTTPSConnection(host, server.server_port, timeout=10, context=context)
    else:
        client = http.client.HTTPConnection(host, server.server_port, timeout=10)
    headers = {"Origin":server.origin, "X-Voice-Desk":"1", "Content-Type":"application/json"}
    if isinstance(data, bytes):
        headers["Content-Type"] = "application/octet-stream"
    elif data is not None:
        data = json.dumps(data).encode()
    headers.update(change or {})
    try:
        client.request("POST" if data is not None else "GET", path, data, headers)
        reply = client.getresponse()
        payload = reply.read()
        if reply.headers.get_content_type() == "application/json":
            payload = json.loads(payload)
        return reply.status, payload, reply.headers
    finally:
        client.close()


class Local(unittest.TestCase):
    def test_private_default(self):
        state = desk.Desk(engine.Muse(), None)
        with running(state) as server:
            self.assertEqual(server.server_address[0], "127.0.0.1")
            for path in desk.PAGES:
                status, _, headers = request(server, path)
                self.assertEqual(status, 200)
                self.assertIn("no-store", headers["Cache-Control"])
                self.assertIn("frame-ancestors 'none'", headers["Content-Security-Policy"])
            for path in ["/.env", "/../desk.py", "/~", "/api/ask", "/assistant.swift"]:
                self.assertEqual(request(server,path)[0],404)
            status, config, _ = request(server, "/api/config", {})
            self.assertEqual(status, 200)
            self.assertEqual(config["muse"], "handoff")
            self.assertFalse(config["sharing"] or config["remote"])
            self.assertFalse(config["apple"])
            for endpoint in ["handoff/submit","handoff/pending","pair"]:
                self.assertEqual(request(server,"/api/"+endpoint,{})[0],404)

    def test_reject_foreign_requests_and_bad_inputs(self):
        with running(desk.Desk(engine.Muse(), None)) as server:
            for bad in [{"Origin":"http://other.invalid"}, {"Origin":"null"}, {"Host":"other.invalid"},
                        {"X-Voice-Desk":""}]:
                self.assertEqual(request(server,"/api/config",{},bad)[0],403)
            self.assertEqual(request(server,"/",None,{"Host":"other.invalid"})[0],403)
            self.assertEqual(request(server,"/api/ask",{},{"Content-Type":"text/plain"})[0],415)
            self.assertEqual(request(server,"/api/listen",{})[0],415)
            # Oversize requests are rejected from their headers. Do not race the
            # server's socket close by uploading a body it must never consume.
            for route, data, size in [("/api/listen",b"",engine.MAX_PCM+2),("/api/ask",{},49_000)]:
                self.assertEqual(request(server,route,data,{"Content-Length":str(size)})[0],413)
            self.assertEqual(request(server,"/api/config",[])[0],400)
            self.assertEqual(request(server,"/api/ask",{"provider":"custom"})[0],400)
            self.assertEqual(request(server,"/api/ask",{"provider":"apple","prompt":"question"})[0],503)
            self.assertEqual(request(server,"/api/ask",{"provider":"muse"})[0],409)

    def test_invented_text_for_room_noise_is_dropped(self):
        def part(text, silence, ratio=0.8):
            return {"text": text, "no_speech_prob": silence, "compression_ratio": ratio}
        self.assertEqual(engine.spoken_words([part(" What color is", 0.01), part(" a lemon?", 0.04)]), "What color is a lemon?")
        self.assertEqual(engine.spoken_words([part(" Okay.", 0.57), part(" All right." * 30, 0.3, 13.2)]), "")
        self.assertEqual(engine.spoken_words([]), "")

    @patch("desk.transcribe", return_value="Maximum length test")
    def test_entire_allowed_audio_body_arrives(self,transcribe):
        pcm=b"\x04\x10"*(engine.MAX_PCM//2)
        with running(desk.Desk(engine.Muse(),None)) as server:
            status, body, _=request(server,"/api/listen",pcm)
            self.assertEqual((status,body),(200,{"text":"Maximum length test"}))
            transcribe.assert_called_once_with(pcm)

    def test_weak_sharing_config_rejected(self):
        for address in ["0.0.0.0","203.0.113.4","127.0.0.1","::","192.168.10.10"]:
            settings = desk.argparse.Namespace(share=address,name="desk.example",cert=None,key=None)
            with self.assertRaises(ValueError):
                desk.share_config(settings)
            if address != "192.168.10.10":
                settings.cert = settings.key = "unused"
                with self.assertRaises(ValueError):
                    desk.share_config(settings)

    @patch("engine.can_listen",return_value=True)
    def test_audio_limit_and_silence(self,_):
        for buf in [b"",bytes(321),bytes(9_001),bytes(engine.MAX_PCM+2),bytes(16_000)]:
            with self.assertRaises(engine.Problem):
                engine.transcribe(buf)

    def test_pair_limits(self):
        state=desk.Desk(engine.Muse(),None,True)
        code=state.pin
        for _ in range(5):
            with self.assertRaises(engine.Problem):
                state.pair("invalid")
        with self.assertRaises(engine.Problem):
            state.pair(code)
        state=desk.Desk(engine.Muse(),None,True)
        state.deadline=time.monotonic()-1
        with self.assertRaises(engine.Problem):
            state.pair(state.pin)


class PersonalMuse(unittest.TestCase):
    def test_aliases(self):
        for host in ["-oBad","fake;command","host\nbad","../config","this host","x$(1)"]:
            with self.assertRaises(ValueError):
                engine.Muse(ssh_host=host)
        connector=engine.Muse(ssh_host="voice-box")
        self.assertIn("BatchMode=yes",connector.prefix)
        self.assertIn("StrictHostKeyChecking=yes",connector.prefix)
        self.assertEqual(connector.prefix[-2:],["voice-box","musegadget"])
        for invalid in ["","bad",None,["bad"],str(uuid.uuid1())]:
            with self.assertRaises(engine.Problem):
                connector.ask(invalid,"Never delivered")

    def test_side_chat_stdin_optional_partial_no_retry(self):
        with tempfile.TemporaryDirectory() as folder:
            helper=Path(folder)/"fixture.py"
            helper.write_text("""
import sys,uuid
from pathlib import Path
assert sys.argv[1:3]==['send-user-msg','--session-id']
assert uuid.UUID(sys.argv[3]).version==4
assert sys.argv[4:]==['--wait','60','-']
with Path(__file__).with_suffix('.sent').open('a') as f: print(sys.argv[3],file=f)
message=sys.stdin.read()
if message=='timeout': sys.exit(3)
if message=='partial': print('First half'); sys.exit(3)
if message=='fail': print('Private details',file=sys.stderr); sys.exit(1)
print('Fixture: '+message)
""",encoding="utf-8")
            connector=engine.Muse()
            connector.prefix=[sys.executable,str(helper)]
            state=desk.Desk(connector,None)
            with running(state) as server:
                config=request(server,"/api/config",{})[1]
                self.assertEqual(config["muse"],"direct")
                message="--image /tmp/ignored & 'Quoted'\nTo be read verbatim."
                payload={"provider":"muse","chat":config["chat"],"prompt":message}
                self.assertEqual(request(server,"/api/ask",payload)[0],409)
                payload["confirmed"]=True
                bad=dict(payload,chat=state.fresh_chat(True))
                self.assertEqual(request(server,"/api/ask",bad)[0],409)
                self.assertFalse(helper.with_suffix(".sent").exists())
                for _ in range(2):
                    status,reply,_=request(server,"/api/ask",payload)
                    self.assertEqual((status,reply),(200,{"answer":"Fixture: "+message,"partial":False}))
                payload["chat"]=request(server,"/api/new",{})[1]["chat"]
                status,reply,_=request(server,"/api/ask",dict(payload,prompt="partial"))
                self.assertEqual(status,200)
                self.assertEqual(reply,{"answer":"First half","partial":True})
                for value in ["timeout","fail"]:
                    status,reply,_=request(server,"/api/ask",dict(payload,prompt=value))
                    self.assertEqual(status,502)
                    self.assertNotIn("Private details",str(reply))
                ids=helper.with_suffix(".sent").read_text().splitlines()
                self.assertEqual(len(ids),5)
                self.assertEqual(ids[0],ids[1])
                self.assertNotEqual(ids[0],ids[2])


class TwoScreens(unittest.TestCase):
    def test_expiry_and_cancel(self):
        state=desk.Desk(engine.Muse(),None,True)
        first=state.handoff("submit",{"prompt":"First"},True)
        with self.assertRaises(engine.Problem):
            state.handoff("submit",{"prompt":"Second"},True)
        self.assertEqual(state.handoff("pending",{},False)["prompt"],"First")
        state.handoff("cancel",first,True)
        self.assertIsNone(state.draft)
        other=state.handoff("submit",{"prompt":"Other"},True)
        with self.assertRaises(engine.Problem):
            state.handoff("deliver",dict(first,answer="wrong"),False)
        state.draft["until"]=0
        with self.assertRaises(engine.Problem):
            state.handoff("collect",other,True)
        self.assertIsNone(state.draft)

    @unittest.skipUnless(shutil.which("openssl"),"needs openssl for ephemeral loopback fixture")
    def test_https_review_and_reply(self):
        with tempfile.TemporaryDirectory() as tmp:
            key=Path(tmp)/"key.pem"
            cert=Path(tmp)/"cert.pem"
            subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-keyout",str(key),
                            "-days","1","-subj","/CN=localhost","-addext","subjectAltName=DNS:localhost",
                            "-out",str(cert)],stdout=subprocess.DEVNULL,stderr=subprocess.PIPE,check=True)
            tls=desk.share_config(desk.argparse.Namespace(share="192.168.10.10",name="localhost",cert=cert,key=key))
            client=ssl.create_default_context(cafile=str(cert))
            s=desk.Desk(engine.Muse(),None,True)
            with running(s) as mac,running(s,tls) as device:
                code=s.pin
                def paired(path,data,cookie=""):
                    return request(device,"/api/"+path,data,{"Cookie":cookie},client)
                self.assertEqual(paired("config",{})[0],401)
                status,_,headers=paired("pair",{"code":code})
                self.assertEqual(status,200)
                cookie=headers["Set-Cookie"]
                for flag in ["Secure","HttpOnly","SameSite=Strict"]:
                    self.assertIn(flag,cookie)
                cookie=cookie.split(";")[0]
                self.assertEqual(paired("pair",{"code":code})[0],403)
                self.assertTrue(paired("config",{},cookie)[1]["remote"])
                self.assertEqual(paired("open-muse",{},cookie)[0],404)
                self.assertEqual(paired("handoff/pending",{},cookie)[0],403)
                status,item,_=paired("handoff/submit",{"prompt":"Test only"},cookie)
                self.assertEqual(status,200)
                self.assertEqual(paired("handoff/collect",item,cookie)[1]["state"],"waiting")
                self.assertEqual(request(mac,"/api/handoff/pending",{})[1]["id"],item["id"])
                self.assertEqual(paired("handoff/deliver",dict(item,answer="Fake"),cookie)[0],403)
                self.assertEqual(request(mac,"/api/handoff/deliver",dict(item,answer="Returned"))[0],200)
                self.assertEqual(paired("handoff/collect",item,cookie)[1]["answer"],"Returned")
                self.assertEqual(paired("handoff/collect",item,cookie)[0],410)
                self.assertIsNone(s.draft)
                s.until=0
                self.assertEqual(paired("config",{},cookie)[0],401)


if __name__=="__main__":
    unittest.main()
