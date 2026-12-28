#!/usr/bin/env python3
"""Birden çok günlüklü, boş bir deneme sunucusunu uydurma verilerle hazırlar ve testCokGunluk için ortam değişkenlerini yazar.
Sunucu ayrıca --plans.enabled=true ile başlatıldıysa testPaketler için yeni bir ailenin davetini de yazar.

Kullanım: cok-gunluk.py SUNUCUNUN_GÜNLÜK_DOSYASI API_ADRESİ TELEFON_ADRESİ
Örnek:    cok-gunluk.py many.log http://127.0.0.1:8083/api/v1 192.168.1.20:8444
Sunucu "kisisel,telefon" profilleri ve --diary.many=true ile, kendi klasöründe başlatılmış olmalıdır.
"""
import datetime, http.cookiejar, json, re, sys, urllib.parse, urllib.request, uuid

log, api, phone = open(sys.argv[1], encoding="utf-8").read(), sys.argv[2], sys.argv[3]
setup = re.search(r"Kurulum kodu: (\S+)", log).group(1)
code = re.search(r"güvenlik kodu: (\S+)", log).group(1).replace("-", "")
cookies = http.cookiejar.CookieJar()
# Sunucu bu bilgisayardadır; vekil sunucu kullanılmaz.
browser = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(cookies))


def call(method, path, body=None, diary=None):
    headers = {"Content-Type": "application/json"}
    headers.update({"X-XSRF-TOKEN": c.value for c in cookies if c.name == "XSRF-TOKEN"})
    if diary:
        headers["Diary-Id"] = diary
    request = urllib.request.Request(api + path, None if body is None else json.dumps(body).encode(), headers, method=method)
    text = browser.open(request, timeout=60).read()
    return json.loads(text) if text else None


def show(variable, invite):
    print(f"TEST_RUNNER_{variable}=bakimgunlugu://davet?" + urllib.parse.urlencode({"sunucu": phone, "davet": invite, "kod": code}))


call("GET", "/session")
call("POST", "/people", {"code": setup, "login": "anne", "name": "Anne", "password": "uydurma sifre " + uuid.uuid4().hex})
until = (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(days=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
for name, variable in (("Ece", "FIRST"), ("Can", "SECOND")):
    diary = call("POST", "/account/diaries", {"name": name})["id"]
    role, member = call("GET", "/members", diary=diary)["roles"][0], str(uuid.uuid4())
    call("PUT", f"/members/{member}", {"name": "Teyze", "role": role["code"], "permissions": role["permissions"], "until": until}, diary)
    invite = call("POST", f"/members/{member}/invite", diary=diary)["code"]
    show(f"MANY_{variable}", invite)
if call("GET", "/account/plan")["enabled"]:
    show("PLANS", call("POST", "/account/family-invites", {"note": "Deneme"})["code"])
