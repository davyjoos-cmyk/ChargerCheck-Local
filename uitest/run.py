
import subprocess,re,time,sys,base64,io,json,os
from PIL import Image
P='be.chargercheck.local'; TY=345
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
    x={'Live':135,'Testen':405,'Batterij':675,'Logboek':945}[t]; sh(f'input tap {x} {TY}'); time.sleep(1.5); top()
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
import datetime
D=[dict(date=int((datetime.datetime.now()-datetime.timedelta(days=i)).strftime('%Y%m%d')),onMah=1500+60*(6-i),onMs=4*H,offMah=350,offMs=12*H,nightMah=(210 if i==0 else 80),nightMs=6*H,hotMs=0) for i in range(12)]
for i,x in enumerate(S): x['charger']='c1' if i%2 else 'c2'; x['confirmed']=True
C=[dict(id='c1',name='Xiaomi 120W',category='WALL',ports=[]),dict(id='c2',name='Anker 30W',category='WALL',ports=[])]
for i in range(1,5):
    for y in (S[0],S[3]):
        z=json.loads(json.dumps(y)); z['start']-=i*30*24*H; z['end']-=i*30*24*H; z['mah']*=1+0.008*i; z.pop('fullAt',None); S.append(z)

for k,x in enumerate(S):
    x['on']=[300000,300000*20*1.0,300000*50.0]; x['off']=[300000,300000*(30+k%3)*1.0,300000*55.0]; x['counter1']=37.5*x['endLevel']; x['counter0']=37.5*x['startLevel']; x['confirmed']=(k<4)
    if k>=4: x.pop('charger',None)
for i,x in enumerate(D): x['netMah']=[120,300,260,500]; x['netMs']=[8*H,2*H,5*H,2*H]
DC=[dict(start=now-(3*i+1)*24*H,end=now-(3*i+1)*24*H+9*H,**{'from':95},to=30,mah=2440,onMs=3*H,offMs=6*H) for i in range(4)]
for n,o in (('sessions',S),('tests',T),('days',D),('chargers',C),('discharges',DC)):
    json.dump(o,open(f'/tmp/{n}.json','w')); subprocess.run(['adb','push',f'/tmp/{n}.json','/data/local/tmp/'],capture_output=True); sh(f'chmod 644 /data/local/tmp/{n}.json; run-as {P} mkdir -p files; run-as {P} cp /data/local/tmp/{n}.json files/')
xml='<map><int name="designMah" value="5000" /><string name="discharge">%d 71 1 5400000 12600000 2660</string><string name="jumps">%d 34 29\n%d 18 13</string></map>'%(now-18000000,now-86400000,now-200000000)
open('/tmp/s.xml','w').write(xml); subprocess.run(['adb','push','/tmp/s.xml','/data/local/tmp/']); sh(f'chmod 644 /data/local/tmp/s.xml; run-as {P} mkdir -p shared_prefs; run-as {P} cp /data/local/tmp/s.xml shared_prefs/settings.xml')
sh('settings put global hide_error_dialogs 1'); sh(f'cmd locale set-app-locales {P} --user 0 --locales nl-BE'); time.sleep(40)
sh('settings put system screen_off_timeout 1800000')
sh('dumpsys battery unplug'); bat(level=44,status=3)
sh(f'am start -n {P}/.MainActivity'); time.sleep(9); ui(); crash('start')

print('DISCHARGE',re.findall('discharge">[^<]*',sh(f'run-as {P} cat shared_prefs/settings.xml')))
b=find('Testen',ui()); print('TABY',b and b.groups()); TY=(int(b[2])+int(b[4]))//2 if b else 345

def seg(n): shot(n)
time.sleep(14); shot('01_live')
sh('input tap 250 800'); time.sleep(2); shot('02_meter'); sh('input tap 250 800'); time.sleep(1)
tap('Warmte'); shot('03_warmte'); tap('Prognose'); shot('04_prognose_leeg'); tap('Vergelijk'); shot('05_vergelijk')
bat(ac=1,status=2); time.sleep(4)
for l in range(45,49): bat(level=l); time.sleep(16)
top(); tap('Vergelijk'); time.sleep(1); shot('06_vergelijk_live'); tap('Andere beurt'); shot('07_kies'); m=re.search(r'text="(\d+ \w+ \d\d:\d\d[^"]*Anker[^"]*)"',ui()); print('OPTIE',m and m[1][:60]); tap(m[1][:12],0) if m else sh('input keyevent 4'); time.sleep(1); shot('08_lader_tegen_lader')
tap('Prognose'); time.sleep(1); shot('09_prognose_laden'); sh('input tap 800 1500'); time.sleep(.6); shot('10_prognose_tik'); crash('grafieken')
tap('Volledig scherm'); time.sleep(4); shot('11_volledig'); tap('Sluiten',0); time.sleep(2); crash('volledig')
tap('Stroom'); 
tab('Testen'); shot('12_testen'); tap('Kiezen'); tap('Xiaomi',0); tap('Lader meten'); time.sleep(4); shot('13_wacht_scherm')
print('SVC tijdens',sh(f'dumpsys activity services {P} | grep -E "isForeground"').strip())
sh('input keyevent KEYCODE_SLEEP'); time.sleep(62); sh('input keyevent KEYCODE_WAKEUP'); time.sleep(1); sh('wm dismiss-keyguard'); time.sleep(3); shot('14_meting_klaar'); tap('Sluiten',0); print('SVC na',repr(sh(f'dumpsys activity services {P} | grep -E "isForeground"').strip()))
crash('meting'); tests=json.loads(sh(f'run-as {P} cat files/tests.json') or '[]'); print('TEST',tests[-1:] )
tab('Batterij'); shot('15_batterij'); 
for n in ('16_b2','17_b3','18_b4'): sh('input swipe 500 1900 500 700 500'); time.sleep(1); shot(n)
top(); tap('Vervangadvies'); shot('19_advies'); tap('Sluiten',0); tap('Scherm tijdens het laden'); shot('20_scherm'); tap('Sluiten',0); crash('batterij')
tab('Logboek'); tap('Automatisch loggen',0); sh('input tap 540 1240'); time.sleep(2); tap('Laadbeurten',4); sh('input swipe 500 1700 500 700 400'); time.sleep(1); shot('21_logboek')
x=[t for t in text() if re.match(r'\d+ \w+\.? \d\d:\d\d',t)]; print('RIJEN',x[:4]); tap(x[1][:12],0); time.sleep(1); shot('22_beurt'); sh('input swipe 500 1500 500 900 300'); tap('Lader',2); time.sleep(1); shot('23_kies_lader'); tap('Anker',0); time.sleep(1); tap('Sluiten',2); time.sleep(2); shot('24_na_wijziging'); print('RIJEN NA',[t for t in text() if re.match(r'\d+ \w+\.? \d\d:\d\d',t)][:4]); crash('logboek')
bat(ac=0,status=3); time.sleep(8); sh('svc wifi disable'); time.sleep(12); sh('input keyevent KEYCODE_HOME'); bat(level=47); time.sleep(3); bat(level=42); time.sleep(4); sh('svc wifi enable'); time.sleep(12)
print('SPRONG',re.findall('jumps">[^<]*',sh(f'run-as {P} cat shared_prefs/settings.xml'))); d=json.loads(sh(f'run-as {P} cat files/days.json')); print('NET',d[0])
sh('settings put system font_scale 1.3'); sh(f'am start -n {P}/.MainActivity'); time.sleep(5); tab('Live'); shot('25_groot'); crash('eind'); print('KLAAR zonder crash')
