import subprocess as sp,re,time,json,os
from PIL import Image,ImageDraw
OUT='sonuc';os.makedirs(OUT,exist_ok=True);P='com.sade.notlar'
def a(*c,**k):return sp.run(['adb',*c],capture_output=True,timeout=120,**k)
def sh(c):return a('shell',c).stdout.decode()
n=[0]
def shot(name):
    time.sleep(1.5);n[0]+=1
    open(f'{OUT}/{n[0]:02d}_{name}.png','wb').write(a('exec-out','screencap','-p').stdout)
def dump():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml');x=sh('cat /sdcard/u.xml')
        if '<node' in x:return x
        time.sleep(1)
    return ''
def find(t,attr='text'):
    m=re.search(r'<node[^>]*?\b%s="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%(attr,re.escape(t)),dump())
    if not m:print('YOK:',t);return None
    b=list(map(int,m.groups()));return ((b[0]+b[2])//2,(b[1]+b[3])//2,b)
def tap(t,attr='text'):
    f=find(t,attr)
    if f:sh(f'input tap {f[0]} {f[1]}');time.sleep(1)
    return f
def log(*x):print(*x,flush=True)
a('root');time.sleep(3);a('wait-for-device')
sh('wm density 480; settings put system accelerometer_rotation 0; settings put global window_animation_scale 0; settings put global transition_animation_scale 0')
log(a('install','-r','app/build/outputs/apk/release/app-release.apk'))
sh(f'am start -W -n {P}/.MainActivity');shot('bos')
ph=[]
for i,(c,s,note) in enumerate([('#5b8a72',(1600,1200),'Tezgah arkasında nem var, silikon yenilenecek'),('#b08d57',(1200,1600),'Dolap kapağı sürtüyor.\nMenteşe ayarı gerekiyor.'),('#5673a0',(1600,1200),''),('#9c5b6b',(1600,1200),'Uzun not '*30)]):
    im=Image.new('RGB',s,c);d=ImageDraw.Draw(im);d.rectangle((200,200,700,600),fill='#eeeeee');d.ellipse((800,600,1100,900),fill='#333333');im.save(f'p{i}.jpg')
    ph.append(dict(id=f'p{i}',file=f'p{i}.jpg',takenAt=1797000000000+i*3600000,note=note,burnNote=False,shapes=[]))
json.dump(dict(id='k1',name='Mutfak tadilatı',createdAt=1797000000000,photos=ph),open('folder.json','w'))
D=f'/data/data/{P}/files/folders/k1';sh(f'mkdir -p {D}')
for f in ['folder.json']+[f'p{i}.jpg' for i in range(4)]:a('push',f,D+'/'+f)
u=sh(f'stat -c %u /data/data/{P}/files').strip();sh(f'chown -R {u}:{u} {D}; restorecon -R /data/data/{P}')
sh(f'am force-stop {P}; am start -W -n {P}/.MainActivity');shot('klasorler')
tap('Mutfak tadilatı');shot('liste')
def row(i):
    ims=re.findall(r'content-desc="Fotoğraf \d+"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',dump());b=list(map(int,ims[i]));return (b[0]+b[2])//2,(b[1]+b[3])//2
r0,r2=row(0),row(2);sh(f'input draganddrop {r0[0]} {r0[1]} {r2[0]} {r2[1]+20} 2500');shot('surukleme_sonrasi')
order=lambda:json.loads(sh(f'cat {D}/folder.json'))['photos']
log('sira',[p['id'] for p in order()])
x,y=row(1);log('acilan',order()[1]['id']);W,H=Image.open(order()[1]['file']).size
sh(f'input tap {x} {y}');time.sleep(2);shot('duzenleme')
def cv():
    c=find('Fotoğraf','content-desc')[2];k=min((c[2]-c[0])/W,(c[3]-c[1])/H);return (c[0]+c[2]-W*k)/2,(c[1]+c[3]-H*k)/2,W*k,H*k
C=cv();log('tuval',C)
def pt(u,v):return f'{int(C[0]+u*C[2])} {int(C[1]+v*C[3])}'
def sw(u,v,q,w,t=700):sh(f'input swipe {pt(u,v)} {pt(q,w)} {t}');time.sleep(.6)
def tp(u,v):sh(f'input tap {pt(u,v)}');time.sleep(.8)
tap('Daire');sw(.3,.3,.6,.6);shot('daire_cizildi')
tp(.45,.3);shot('daire_secildi')
sw(.6,.6,.8,.8);shot('daire_buyudu')
sw(.55,.55,.4,.45);shot('daire_tasindi')
tap('Geri al','content-desc');shot('geri_al')
tap('Yinele','content-desc');shot('yinele')
tap('Dikdörtgen');sw(.75,.05,.95,.2);tp(.75,.12);shot('dikdortgen_secildi');tap('Sil');shot('dikdortgen_silindi')
tap('Metin');tp(.3,.75);time.sleep(1);sh('input text "Burada%snem%svar"');shot('metin_sor');tap('Ekle');shot('metin_eklendi')
log('tuval sabit mi',cv()==C,sh('dumpsys input_method | grep -o mInputShown=.*'))
tap('Çerçeve');tap('Arka plan Beyaz','content-desc');shot('metin_cerceve_zemin')
f=find('Arka plan saydamlığı','content-desc')
if f:b=f[2];sh(f'input swipe {b[0]+24} {f[1]} {(b[0]+b[2])//2} {f[1]} 600')
shot('metin_saydam')
sw(.3,.825,.1,.9);shot('metin_buyudu')
tap('Tamam');shot('bitti')
sh('settings put system user_rotation 1');time.sleep(2);shot('yatay');sh('settings put system user_rotation 0');time.sleep(2)
tap('Ok');sw(.9,.9,.7,.5)
sh('input keyevent 4');time.sleep(2);shot('liste_isaretli')
log(json.dumps(order()[1]['shapes']))
tap("Excel'e aktar");tap('Asıl resimleri yan sütuna ekle');tap('Asılları ayrıca ZIP olarak hazırla (hiç dokunulmadan)');shot('aktar_penceresi')
tap('Aktar');time.sleep(8);shot('dosyalar')
tap('Paylaş');time.sleep(2);shot('paylas');sh('input keyevent 4')
a('pull',f'/data/data/{P}/files/exports',OUT+'/')
sh('cmd uimode night yes');time.sleep(2);sh(f'am force-stop {P}; am start -W -n {P}/.MainActivity');tap('Mutfak tadilatı');shot('koyu_liste')
x,y=row(1);sh(f'input tap {x} {y}');time.sleep(2);tp(.3,.8);shot('koyu_duzenleme');sh('input keyevent 4');time.sleep(1)
tap('Fotoğraf çek');time.sleep(6);shot('kamera')
open(OUT+'/logcat.txt','w').write(sh('logcat -d -b crash')+'\n---\n'+sh("logcat -d *:E | grep -i notlar | tail -50"))
