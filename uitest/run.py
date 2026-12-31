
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
T=[dict(time=now-5*24*H,charger=c,cable=k,rated=r,ma=w*250,w=w,maxW=w+2,v=4.0,spread=3,dips=0,level=l,temp=33.0) for c,k,r,w,l in [('Xiaomi 120W','Origineel',120,58.0,35),('Anker 30W','Baseus',30,21.5,40),('Lader 1','',None,17.2,79)]]
for n,o in (('sessions',S),('tests',T)):
    json.dump(o,open(f'/tmp/{n}.json','w')); subprocess.run(['adb','push',f'/tmp/{n}.json','/data/local/tmp/'],capture_output=True); sh(f'chmod 644 /data/local/tmp/{n}.json; run-as {P} mkdir -p files; run-as {P} cp /data/local/tmp/{n}.json files/')
sh(f'run-as {P} mkdir -p shared_prefs'); sh(f"echo '<map><int name=\"designMah\" value=\"5000\" /></map>' > /data/local/tmp/s.xml; chmod 644 /data/local/tmp/s.xml; run-as {P} cp /data/local/tmp/s.xml shared_prefs/settings.xml")
sh('settings put global hide_error_dialogs 1'); sh(f'cmd locale set-app-locales {P} --user 0 --locales nl-BE'); time.sleep(40)
sh('settings put system screen_off_timeout 1800000')
sh('dumpsys battery unplug'); bat(level=44,status=3)
sh(f'am start -n {P}/.MainActivity'); time.sleep(9); ui(); crash('start')

bat(ac=1,status=2); time.sleep(3)
def names(): return re.findall(r'"name":"([^"]*)"',sh(f'run-as {P} cat files/chargers.json'))
def has(t): return find(t,ui()) is not None
tab('Testen'); print('NAMEN start',names())
tap('Lader 1'); shot('1_detail'); tap('Wijzigen',0); shot('2_wijzigen'); tap('Naam en gegevens',0); shot('3_bewerken')
f=re.findall(r'class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',ui())[0]; a,b,c,d=map(int,f)
sh(f'input tap {c-20} {(b+d)//2}'); time.sleep(.5); sh('input keyevent 123'); [sh('input keyevent 67') for _ in range(9)]
tap('Opslaan',0); time.sleep(1); shot('4_leeg'); print('NAMEN na leeg opslaan',names(),'venster open:',has('Lader bewerken'))
sh('input text Xiaomi%s120W%s2'); time.sleep(1); tap('Opslaan',0); time.sleep(1); print('NAMEN na hernoemen',names()); shot('5_hernoemd')
top(); tap('Kiezen'); shot('6_kies'); tap('Nieuwe lader',0); time.sleep(1); shot('7_nieuw'); sh('input text Ugreen%s65W'); time.sleep(.7)
sh('input tap 540 120'); time.sleep(1); print('NAMEN buiten getikt, venster open:',has('Nieuwe lader'))
tap('Opslaan',0); time.sleep(1); print('NAMEN na nieuw',names()); shot('8_nieuw_klaar')
tap('Lader meten'); time.sleep(40); shot('9_gemeten'); tap('Wijzigen',0); tap('Andere lader',0); tap('Anker',0); time.sleep(1); top(); tap('Vergelijking',4); time.sleep(1); shot('10_andere'); crash('naam')
sh(f'am force-stop {P}'); sh(f'am start -n {P}/.MainActivity'); time.sleep(4); print('NAMEN na herstart',names()); tab('Testen'); shot('11_herstart'); crash('eind'); print('KLAAR zonder crash')
