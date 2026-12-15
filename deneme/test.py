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
sh('wm size 1080x2280; wm density 480; settings put system accelerometer_rotation 0; settings put global window_animation_scale 0; settings put global transition_animation_scale 0')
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
sh('input draganddrop 500 400 500 1300 2500');shot('surukleme_sonrasi')
log('sira',[p['id'] for p in json.loads(sh(f'cat {D}/folder.json'))['photos']])
sh('input tap 600 400');time.sleep(2);shot('duzenleme')
shapes=lambda:(sh('input keyevent 4'),time.sleep(1.5),json.loads(sh(f'cat {D}/folder.json')))[2]
tap('Daire');sh('input swipe 350 900 750 1150 600');shot('daire_cizildi')
sh('input tap 550 1025');shot('daire_secildi')
sh('input swipe 750 1150 900 1250 800');shot('daire_buyudu')
sh('input swipe 620 1050 620 900 800');shot('daire_tasindi')
tap('Geri al','content-desc');shot('geri_al')
tap('Yinele','content-desc');shot('yinele')
tap('Dikdörtgen');sh('input swipe 100 1250 300 1400 500');sh('input tap 200 1250');tap('Sil');shot('dikdortgen_silindi')
tap('Metin kutusu');sh('input tap 200 700');time.sleep(2);sh('input text "Burada%snem%svar"');shot('metin_sor');tap('Ekle');shot('metin_eklendi')
tap('Çerçeve');tap('Arka plan Beyaz','content-desc');shot('metin_cerceve_zemin')
f=find('Arka plan saydamlığı','content-desc')
if f:b=f[2];sh(f'input swipe {b[0]+50} {f[1]} {(b[0]+b[2])//2} {f[1]} 600')
shot('metin_saydam')
tap('Tamam');shot('bitti')
sh('settings put system user_rotation 1');time.sleep(2);shot('yatay');sh('settings put system user_rotation 0');time.sleep(2)
tap('Ok');sh('input swipe 900 800 700 1000 500')
sh('input keyevent 4');time.sleep(2);shot('liste_isaretli')
log(sh(f'cat {D}/folder.json'))
tap("Excel'e aktar");tap('Asıl resimleri yan sütuna ekle');tap('Asılları ayrıca ZIP olarak hazırla (hiç dokunulmadan)');shot('aktar_penceresi')
tap('Aktar');time.sleep(8);shot('dosyalar')
tap('Paylaş');time.sleep(2);shot('paylas');sh('input keyevent 4')
a('pull',f'/data/data/{P}/files/exports',OUT+'/')
sh('cmd uimode night yes');time.sleep(2);sh(f'am force-stop {P}; am start -W -n {P}/.MainActivity');tap('Mutfak tadilatı');shot('koyu_liste')
sh('input tap 600 400');time.sleep(2);shot('koyu_duzenleme');sh('input keyevent 4');time.sleep(1)
tap('Fotoğraf çek');time.sleep(6);shot('kamera')
open(OUT+'/logcat.txt','w').write(sh('logcat -d -b crash')+'\n---\n'+sh("logcat -d *:E | grep -i notlar | tail -50"))
