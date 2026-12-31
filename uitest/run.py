
import subprocess,re,time,sys,base64,io,json,os
from PIL import Image
P='be.chargercheck.local'
def sh(c): return subprocess.run(['adb','shell',c],capture_output=True,text=True).stdout
def shot(n):
    d=subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout
    i=Image.open(io.BytesIO(d)).convert('RGB'); i.thumbnail((560,1200)); b=io.BytesIO(); i.save(b,'JPEG',quality=55)
    s=base64.b64encode(b.getvalue()).decode()
    for k in range(0,len(s),3000): print(f'\nSHOT|{n}|{s[k:k+3000]}|',flush=True)
def ui():
    for _ in range(3):
        sh('rm -f /sdcard/u.xml'); sh('uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
        m=re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]',x)
        if m: sh(f'input tap {int(m[1])+30} {int(m[2])+30}'); time.sleep(1); continue
        if x: return x
    return ''
def find(t,x): return re.search(r'text="%s[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(t),x,re.I)
def tap(t,scroll=8,quiet=False):
    for k in range(scroll+1):
        m=find(t,ui())
        if m:
            a,b,c,d=map(int,m.groups())
            if d-b>15: sh(f'input tap {(a+c)//2} {(b+d)//2}'); time.sleep(1.2); return True
        if k<scroll: sh('input swipe 500 1500 500 750 300' if k<scroll-0 else ''); time.sleep(.8)
    if not quiet: print('NIET GEVONDEN',t)
    return False
def top(): [sh('input swipe 500 700 500 2000 120') for _ in range(5)]; time.sleep(1)
def tab(t):
    x={'Live':135,'Testen':405,'Batterij':675,'Logboek':945}[t]; sh(f'input tap {x} 2265'); time.sleep(1.5); top()
def text(): return re.findall(r'text="([^"]+)"',ui())
def bat(**k):
    for a,b in k.items(): sh(f'dumpsys battery set {a} {b}')
def field(i,v):
    f=re.findall(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',ui())
    if i>=len(f): print('GEEN VELD',i); return
    a,b,c,d=map(int,f[i]); sh(f'input tap {(a+c)//2} {(b+d)//2}'); time.sleep(.7); sh(f'input text {v}'); time.sleep(.5)
def crash(w):
    c=subprocess.run(['adb','logcat','-d','-b','crash'],capture_output=True,text=True).stdout
    if P in c: print('CRASH bij',w,c[-2500:]); sys.exit(1)
now=int(time.time()*1000); H=3600000
def ses(d,h0,a,b,w,t):
    s=now-d*24*H-h0*H; n=(b-a)
    cur=[[l,60000,(w if l<60 else w*(1-(l-60)/50))*60000] for l in range(a,b+1)]
    wh=sum(c[2] for c in cur)/H; wq=0.194; cur=[[l,int(wq/(c[2]/60000)*3.6e6),wq*3.6e6] for l,c in zip(range(a,b+1),cur)]; wh=wq*n; ms=sum(c[1] for c in cur)
    o=dict(start=s,startLevel=a,end=s+ms,endLevel=b,plug=1,mah=wh/3.87*1000,wh=wh,chargeMs=ms,idleMs=0,idleMaMs=0,maxW=w,maxTemp=t,curve=cur)
    if b==100: o['fullAt']=s+ms-1000
    return o
S=[ses(d,(d*3)%5,a,b,w,t) for d,a,b,w,t in [(1,20,100,60,38.5),(3,8,95,45,41.2),(5,35,80,25,36),(8,15,100,62,42.3),(12,50,99,18,35),(16,9,88,55,39.5),(21,30,70,30,34)]]
T=[dict(time=now-5*24*H,charger=c,cable=k,rated=r,ma=w*250,w=w,maxW=w+2,v=4.0,spread=3,dips=0,level=l,temp=33.0) for c,k,r,w,l in [('Xiaomi 120W','Origineel',120,58.0,35),('Anker 30W','Baseus',30,21.5,40),('Anker 30W','Temu',30,12.1,82)]]
for n,o in (('sessions',S),('tests',T)):
    json.dump(o,open(f'/tmp/{n}.json','w')); subprocess.run(['adb','push',f'/tmp/{n}.json','/data/local/tmp/'],capture_output=True); sh(f'chmod 644 /data/local/tmp/{n}.json; run-as {P} mkdir -p files; run-as {P} cp /data/local/tmp/{n}.json files/')
sh(f'run-as {P} mkdir -p shared_prefs'); sh(f"echo '<map><int name=\"designMah\" value=\"5000\" /></map>' > /data/local/tmp/s.xml; chmod 644 /data/local/tmp/s.xml; run-as {P} cp /data/local/tmp/s.xml shared_prefs/settings.xml")
sh('settings put global hide_error_dialogs 1'); sh(f'cmd locale set-app-locales {P} --user 0 --locales nl-BE'); time.sleep(40)
sh('settings put system screen_off_timeout 1800000')
sh('dumpsys battery unplug'); bat(level=44,status=3)
sh(f'am start -n {P}/.MainActivity'); time.sleep(9); ui(); crash('start')
bat(ac=1,status=2); time.sleep(5)
for l in range(45,51): bat(level=l); time.sleep(12)
bat(ac=0,status=3); time.sleep(8)
tab('Logboek'); shot('29_logboek'); tap('Automatisch loggen',0); time.sleep(1); sh('input tap 540 1240'); time.sleep(2)
sh('input swipe 500 1800 500 700 300'); time.sleep(1); shot('30_lijst')
x=[t for t in text() if re.match(r'\d+ \w+\.? \d\d:\d\d',t)]; print('RIJEN',x)
tap(x[0].split('&')[0][:12],0); time.sleep(1); shot('31_beurt'); sh('input swipe 500 1500 500 900 300'); tap('Afspelen',3); time.sleep(3); shot('32_afspelen'); tap('Sluiten'); crash('logboek')
sh('input keyevent KEYCODE_SLEEP'); time.sleep(65); sh('input keyevent KEYCODE_WAKEUP'); time.sleep(2); sh('wm dismiss-keyguard'); time.sleep(2)
pid=sh(f'pidof {P}').strip(); sh(f'run-as {P} kill -9 {pid}'); time.sleep(20); print('PID',pid,'->',sh(f'pidof {P}').strip())
print('PREFS',re.findall(r'<string name="kills">[^<]*',sh(f'run-as {P} cat shared_prefs/settings.xml'))); print('DAGEN',sh(f'run-as {P} cat files/days.json')[:400]); print('FILES',sh(f'run-as {P} ls files databases').split())
sh(f'am start -n {P}/.MainActivity'); time.sleep(4); tab('Logboek'); shot('33_na_kill'); crash('kill')
sh(f'appops set {P} REQUEST_INSTALL_PACKAGES allow'); tab('Live'); tap('Zoek update',14); time.sleep(5); shot('34_update'); tap('Downloaden',0); time.sleep(12); shot('35_installatie')
tap('Update',0,True) or tap('Install',0,True) or tap('Bijwerken',0); time.sleep(10); print('VERSIE',re.findall(r'version(?:Code|Name)=\S+',sh(f'dumpsys package {P}'))[:2])
crash('update'); print('KLAAR zonder crash')
