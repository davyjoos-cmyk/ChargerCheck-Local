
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
    x['sound']=([600000,0,7200000] if k==2 else [600000,0,0]); x['on']=[300000,300000*20*1.0,300000*50.0]; x['off']=[300000,300000*(30+k%3)*1.0,300000*55.0]; x['counter1']=37.5*x['endLevel']; x['counter0']=37.5*x['startLevel']; x['confirmed']=(k<4)
    if k>=4: x.pop('charger',None)
for i,x in enumerate(D): x['soundMah']=[40,0,240]; x['soundMs']=[4*H,0,4*H]; x['nightSoundMs']=(5*H if i%2==0 else 0); x['nightMah']=(210 if i==0 else 290 if i%2==0 else 80); x['netMah']=[120,300,260,500]; x['netMs']=[8*H,2*H,5*H,2*H]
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


sh(f'pm grant {P} android.permission.POST_NOTIFICATIONS')
def prefs(k): return re.findall(k+'[^/]*',sh(f'run-as {P} cat shared_prefs/settings.xml'))
def day(): time.sleep(2); d=json.loads(sh(f'run-as {P} cat files/days.json'))[0]; return d['soundMs'],[round(v,1) for v in d['soundMah']],d['nightSoundMs']

sh(f"pm grant {P} android.permission.POST_NOTIFICATIONS")
time.sleep(6); shot('01_live'); print('FOCUS',sh('dumpsys window | grep mCurrentFocus').strip()); print('TEST trying',prefs('sceneTrying'),prefs('unreal'))
print('NET',subprocess.run(['adb','logcat','-d','-s','ChargerCheck'],capture_output=True,text=True).stdout[-800:])
bat(ac=1,status=2); time.sleep(2); shot('02_flits'); time.sleep(5); shot('03_laden')
sh('input swipe 300 700 800 700 250'); time.sleep(.6); shot('04_gedraaid')
sh('input swipe 500 1700 500 900 400'); time.sleep(1.5); shot('05_scroll'); top()
sh('input tap 540 800'); time.sleep(3); shot('06_cockpit'); sh('input tap 540 800'); time.sleep(1); crash('live')
tap('Warmte'); time.sleep(3); shot('07_neon'); tap('Volledig scherm'); time.sleep(4); tap('Got it',0,True); time.sleep(2); shot('08_volledig'); crash('volledig'); sh('input keyevent BACK'); time.sleep(3)
tab('Testen'); time.sleep(2); shot('09_testen'); tab('Batterij'); time.sleep(3); shot('10_batterij'); tap('Unreal-stijl'); shot('11_stijl'); tap('Sluiten',0); crash('batterij')
tab('Logboek'); time.sleep(3); shot('12_logboek'); sh('input tap 540 700'); time.sleep(2); shot('13_staaf'); sh('input swipe 300 700 900 700 300'); time.sleep(2); shot('14_schuif'); crash('log')
tap('Automatisch loggen',0); time.sleep(2); tab('Testen'); tap('Kiezen'); tap('Xiaomi',0); tap('Scherm tijdens meten'); top(); tap('Lader meten'); time.sleep(8)
def frames(): 
    x=sh("dumpsys SurfaceFlinger --list | grep 'SurfaceView' | grep -i charger | head -1").strip(); sh('sleep 0'); return x
print('NET laag',frames()); shot('15_meten'); u=sh(f"top -b -n 1 -d 1 -p $(pidof {P}) | tail -1").split(); print('NET cpu meten',u[8] if len(u)>8 else u); time.sleep(50); shot('16_klaar'); tap('Sluiten',0); time.sleep(3); u=sh(f"top -b -n 1 -d 1 -p $(pidof {P}) | tail -1").split(); print('NET cpu daarna',u[8] if len(u)>8 else u); crash('meten')
time.sleep(5); print('NET open',re.findall(r'"styled":[^,}]*|"chargeMs":[^,}]*',sh(f'run-as {P} cat files/open.json')))
tab('Live'); tap('Stijl',10); time.sleep(5); ui(); shot('17_gewoon'); print('TEST stijl',prefs('unreal')); tab('Batterij'); shot('18_gewoon_b'); tab('Logboek'); shot('19_gewoon_l'); crash('gewoon')
tab('Live'); tap('Stijl',10); time.sleep(6); shot('20_terug'); print('TEST stijl',prefs('unreal'))
sh(f'am force-stop {P}'); xml2=sh(f'run-as {P} cat shared_prefs/settings.xml').replace('name="sceneTrying" value="false"','name="sceneTrying" value="true"'); open('/tmp/q.xml','w').write(xml2); subprocess.run(['adb','push','/tmp/q.xml','/data/local/tmp/'],capture_output=True); sh(f'chmod 644 /data/local/tmp/q.xml; run-as {P} cp /data/local/tmp/q.xml shared_prefs/settings.xml'); sh(f'am start -n {P}/.MainActivity'); time.sleep(6); shot('21_na_crash')
crash('eind'); print('KLAAR zonder crash')
