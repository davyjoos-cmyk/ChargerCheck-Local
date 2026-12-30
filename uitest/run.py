import subprocess,re,time,sys,base64,io
from PIL import Image
def sh(c): return subprocess.run(['adb','shell',c],capture_output=True,text=True).stdout
def shot(n):
    d=subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout
    i=Image.open(io.BytesIO(d)).convert('RGB'); i.thumbnail((620,1300)); b=io.BytesIO(); i.save(b,'JPEG',quality=60)
    s=base64.b64encode(b.getvalue()).decode()
    for k in range(0,len(s),3000): print(f'SHOT|{n}|{s[k:k+3000]}')
def ui():
    sh('rm -f /sdcard/u.xml'); o=sh('uiautomator dump /sdcard/u.xml 2>&1')
    if 'dumped' not in o: print('DUMPFOUT',o.strip()[:200])
    x=sh('cat /sdcard/u.xml')
    m=re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]',x)
    if m: print('WAIT weggetikt'); sh(f'input tap {int(m[1])+30} {int(m[2])+30}'); time.sleep(1); return ui()
    return x
def tap(t):
    for _ in range(4):
        m=re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(t),ui(),re.I)
        if m:
            a,b,c,d=map(int,m.groups()); sh(f'input tap {(a+c)//2} {(b+d)//2}'); time.sleep(1.5); return
        sh('input swipe 500 1500 500 800 300'); time.sleep(1)
    print('NIET GEVONDEN',t)
P='be.chargercheck.local'
def note():
    print('NOTE',re.findall(r'android\.(?:title|text)=String \((.*?)\)',sh(f'dumpsys notification --noredact | grep -A60 "pkg={P}"'))[:4])
sh('settings put global hide_error_dialogs 1'); sh(f'cmd locale set-app-locales {P} --user 0 --locales nl-BE'); time.sleep(45); sh('am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS')
sh('settings put system screen_off_timeout 600000')
sh('dumpsys battery unplug'); sh('dumpsys battery set level 54'); sh('dumpsys battery set status 3')
sh(f'am start -n {P}/.MainActivity'); time.sleep(9); ui(); shot('1_live_ontladen')
sh('dumpsys battery set ac 1'); sh('dumpsys battery set status 2'); time.sleep(12)
for l in range(55,60): sh(f'dumpsys battery set level {l}'); time.sleep(11)
sh('dumpsys battery set temp 462'); time.sleep(3); shot('2_live_laden_heet')
sh('input swipe 500 1800 500 500 300'); time.sleep(2); shot('3_live_onder'); sh('dumpsys battery set temp 310')
tap('Testen'); shot('4_testen'); tap('Lader meten'); time.sleep(6); shot('5_meting'); time.sleep(34); shot('6_resultaat'); tap('Sluiten')
tap('Twee kabels vergelijken'); time.sleep(40); shot('7_wissel')
sh('dumpsys battery set ac 0'); sh('dumpsys battery set status 3'); time.sleep(3); sh('dumpsys battery set ac 1'); sh('dumpsys battery set status 2'); time.sleep(42); shot('8_kabelresultaat'); tap('Sluiten')
tap('Logboek'); tap('Automatisch loggen'); time.sleep(2); shot('9_permissie'); tap('Allow'); time.sleep(7); note(); shot('10_logboek')
sh('input keyevent KEYCODE_HOME'); time.sleep(12); note()
sh('dumpsys battery set level 60'); time.sleep(12); note(); sh('dumpsys battery set status 5'); time.sleep(12); note()
sh('dumpsys battery set ac 0'); sh('dumpsys battery set status 3'); time.sleep(20); note()
print('WAKELOCK na loskoppelen:',repr(sh('dumpsys power | grep "ChargerCheck:log"')))
sh(f'am start -n {P}/.MainActivity'); time.sleep(3); shot('11_logboek_na'); 
u=ui(); m=re.search(r'text="(\d+ \w+ \d\d:\d\d|\w+ \d+ \d\d:\d\d)"',u); print('BEURT',m and m.group(1)); m and tap(m.group(1)); shot('12_curve'); tap('Sluiten')
tap('Testen'); tap('Verbruik meten'); time.sleep(68); sh('input swipe 500 1800 500 300 300'); time.sleep(1); shot('13_verbruik')
print('JSON',sh(f'run-as {P} ls -l files')); 
# herstart: process weg, service hervat na herinstallatie
subprocess.run(['adb','install','-r','app/build/outputs/apk/debug/app-debug.apk']); time.sleep(8); note()
sh('dumpsys battery set ac 1'); sh('dumpsys battery set status 2'); time.sleep(9); note()
sh('settings put system font_scale 1.3'); sh(f'am start -n {P}/.MainActivity'); time.sleep(4); shot('14_groot_lettertype')
c=subprocess.run(['adb','logcat','-d','-b','crash'],capture_output=True,text=True).stdout
print('SVC',sh(f'dumpsys activity services {P} | grep -E "ServiceRecord|isForeground"')); print('CRASH',c[-3000:] or 'geen')
sys.exit(1 if P in c else 0)
