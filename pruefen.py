import hashlib,json,struct,sys,subprocess,zipfile
d=open("Piks.apk","rb").read()
zipfile.ZipFile("Piks.apk").testzip()
e=d.rfind(b"PK\x05\x06"); cd=struct.unpack("<I",d[e+16:e+20])[0]
assert d[cd-16:cd]==b"APK Sig Block 42"; g=struct.unpack("<Q",d[cd-24:cd-16])[0]; b=d[cd-g-8+8:cd-24]; certs=set(); i=0
while i<len(b):
    n=struct.unpack("<Q",b[i:i+8])[0]; k=struct.unpack("<I",b[i+8:i+12])[0]; v=b[i+12:i+8+n]; i+=8+n
    if k in (0x7109871a,0xf05368c0):
        L=lambda x,o:(x[o+4:o+4+struct.unpack("<I",x[o:o+4])[0]],o+4+struct.unpack("<I",x[o:o+4])[0])
        s,_=L(v,0); s,_=L(s,0); sd,_=L(s,0); _,o=L(sd,0); cs,_=L(sd,o); c,_=L(cs,0); certs.add(hashlib.sha256(c).hexdigest())
print("Zertifikat",certs); assert certs=={"eff8d2d9f3bab81e3f043137b123454a7f4a8fa5db71b7f5d339c4bced2eca52"}
v="1.0.70"; t=open("text.txt").read().strip()
json.dump({"versionCode":170,"versionName":v,"notes":t[:900],"size":len(d),"sha256":hashlib.sha256(d).hexdigest(),"apk":f"https://github.com/gansklebrig/piks/releases/download/v{v}/Piks.apk"},open("version.json","w"),ensure_ascii=False,indent=1)
open("body.md","w").write(t+"\n\nZum Installieren unten **Piks.apk** antippen.")
