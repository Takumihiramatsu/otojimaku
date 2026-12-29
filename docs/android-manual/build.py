import re
QR=open('qr.svg').read()
VER='v1.8.22'
S=[]
def slide(tag,title,body,cls=''):
    S.append((tag,title,body,cls))
B=lambda t:f'<span class="btn">{t}</span>'            # おとじまくのボタン
O=lambda t:f'<span class="os">{t}</span>'              # 端末の設定
def path(*p): return '<span class="path">'+'<i>›</i>'.join(O(x) for x in p)+'</span>'
def steps(*items,start=1): return '<ol class="steps" start="%d">'%start+''.join(f'<li><b class="n">{i}</b><div>{t}</div></li>' for i,t in enumerate(items,start))+'</ol>'
def note(t,kind=''): return f'<div class="note {kind}">{t}</div>'
SC='''<svg class="bg" viewBox="0 0 640 360" preserveAspectRatio="xMidYMid slice"><defs><linearGradient id="sky" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#1b2a4a"/><stop offset="1" stop-color="#3d4f73"/></linearGradient></defs>
<rect width="640" height="360" fill="url(#sky)"/><g fill="#16213a"><rect x="0" y="120" width="90" height="240"/><rect x="100" y="80" width="70" height="280"/><rect x="180" y="150" width="110" height="210"/><rect x="410" y="100" width="80" height="260"/><rect x="500" y="140" width="140" height="220"/></g>
<g fill="#f4cf7a" opacity=".75"><rect x="20" y="150" width="12" height="16"/><rect x="50" y="190" width="12" height="16"/><rect x="118" y="110" width="12" height="16"/><rect x="142" y="170" width="12" height="16"/><rect x="430" y="130" width="12" height="16"/><rect x="460" y="190" width="12" height="16"/><rect x="540" y="170" width="12" height="16"/><rect x="590" y="210" width="12" height="16"/></g>
<rect y="292" width="640" height="68" fill="#0f1729"/><g stroke="#a9bbdc" stroke-width="1.4" opacity=".5">'''+''.join(f'<path d="M{(i*53)%660} {(i*97)%300}l-9 26"/>' for i in range(46))+'''</g>
<g fill="#0a1020"><path d="M255 196a62 46 0 0 1 124 0z"/><rect x="315" y="196" width="4" height="62"/><circle cx="296" cy="222" r="14"/><path d="M278 304v-46a18 20 0 0 1 36 0v46z"/><circle cx="342" cy="226" r="13"/><path d="M325 304v-42a17 19 0 0 1 34 0v42z"/></g></svg>'''
def caps(sounds,lines): return '<div class="snd">'+''.join(f'<span><em>{a}</em>{b}</span>' for a,b in sounds)+'</div><div class="lin">'+''.join(f'<span class="s{k}">{"<em>話者"+k+"</em>" if k!="N" else ""}{t}</span>' for k,t in lines)+'</div>'
def tv(inner,cls=''): return f'<div class="tv {cls}"><div class="scr">{inner}</div><div class="leg"></div></div>'
def phone(inner,cls=''): return f'<div class="phone {cls}"><div class="scr">{inner}</div></div>'
def app(*rows): # スマホ版の画面イメージ
    o='<div class="app"><h6>おとじまく</h6>'
    for k,t in rows:o+={'st':f'<p class="st">{t}</p>','h':f'<p class="h">{t}</p>','b':f'<p class="b">{t}</p>','f':f'<p class="b f">{t}</p>','m':f'<p class="m">{t}</p>'}[k]
    return o+'</div>'
def tbl(head,rows,cls=''): return f'<table class="{cls}"><thead><tr>'+''.join(f'<th>{h}</th>' for h in head)+'</tr></thead><tbody>'+''.join('<tr>'+''.join(f'<td>{c}</td>' for c in r)+'</tr>' for r in rows)+'</tbody></table>'

# 1
S.append(('','',f'''<div class="cover"><div><h1>おとじまく<br>Android版</h1><p class="sub">インストールと使い方</p><p class="meta">Androidスマホ・Android TV（Google TV）<br>アプリの版：{VER}　　作成：2026年12月29日</p></div>
{tv(SC+caps([('雨','ざあざあ')],[('A','雨が降ってきたね'),('B','急いで帰ろう')]),'big')}</div>''','coverpage'))
# 2
slide('共通','使い方は3つ。TVで見るなら、まずBを試す',tbl(['','A　スマホで見る','B　スマホで聞いて、TVに出す','C　TVだけで使う'],[
 ['見る画面','スマホ','TV','TV'],
 ['用意するもの','Androidスマホ','Androidスマホ ＋ TV<br><small>同じWi-Fiにつなぐ</small>','TV ＋ <strong>USBマイク</strong>'],
 ['買い足し','なし','<strong>なし</strong>','USBマイク'],
 ['TVの処理の速さ','関係なし','遅くても使える','必要<small>（9ページで確認）</small>'],
 ['読むページ','4 → 5 → 6','4 → 5 → 7か8 → 9 → 10','7か8 → 9 → 11']],'cmp')
 +'<div class="two">'+note('<b>どの使い方も、スピーカーから音を出します</b>マイクで音を聞き取るためです。補聴器やイヤホンだけに音を出すと、字幕は出ません（12ページ）。','warn')
 +note('<b>映像にぴったり合う字幕は、今はMac版だけです</b>Android版は聞きながら字幕を作るので、1〜2秒ほど遅れて出ます。')+'</div>')
# 3
slide('共通','始める前に、流れと用意するものを確かめる','<div class="cols c55"><div><h3>全体の流れ</h3>'+steps(
 '<b>アプリを入れる</b>　スマホは4ページ、<span class="nb">TVは7・8ページ</span>','<b>許可する</b>　「重ねて表示」と「マイク」','<b>テストする</b>　字幕が重なるか、速さが足りるか','<b>動画を見る</b>　A・B・Cから選ぶ')
 +'<h3>この手順書の印</h3><div class="legend"><p>'+B('効果音＋セリフ')+'<span>「おとじまく」の中のボタン</span></p><p>'+O('設定')+'<span>スマホやTVの設定画面の項目。機種で名前が少し違います</span></p></div></div><div><h3>用意するもの</h3><ul class="dots"><li><b>Android 8以上</b>のスマホ、またはTV</li><li><b>空き容量 約600MB</b><br>Bだけで使うTVは、約10MBの軽量版でも可</li><li><b>GitHubのログイン</b>（Takumihiramatsu）<br>配布ページが非公開のため</li><li>iPhoneには対応していません</li></ul>'
 +note('<b>2027年1月から、入れ方が段階的に変わります</b>Google Play以外のアプリは、開発者の登録がないと、設定の変更と24時間の待ち時間が必要になります。Macから入れる方法（8ページ）は対象外です。','warn')+'</div></div>')
# 4
slide('スマホ','スマホに入れる',f'<div class="cols c64"><div>'+steps(
 'スマホのChromeで<b>GitHubにログイン</b>し、右のQRコードのページを開く',
 '「Assets」の中の <code>otojimaku-android.apk</code> を押す<small>約270MB。Wi-Fiでのダウンロードをすすめます</small>',
 'ダウンロードが終わったら、通知からファイルを開く',
 '「この提供元のアプリを許可」と出たら '+O('設定')+' を押してオンにし、戻る',
 O('インストール')+' を押す<small>Google Play プロテクトの確認が出たら、内容を読んで進めます。Google Playに登録していないアプリなので表示されます</small>')
 +f'</div><div class="qr"><div class="code">{QR}</div><p><b>配布ページ</b><br><a href="https://github.com/Takumihiramatsu/otojimaku/releases/latest">github.com/Takumihiramatsu/<br>otojimaku/releases/latest</a></p><p class="sm">「404」と出たら、GitHubにログインしていません。</p></div></div>'
 +note('<b>入れ終わったら</b>手順4の許可をオフに戻します。新しい版は、同じ手順で上書きできます。設定は残ります。'))
# 5
slide('スマホ','「重ねて表示」を許可し、動くか確かめる','<div class="cols c55"><div>'+steps(
 '「おとじまく」を開き、'+B('表示テスト（約20秒）')+' を押す',
 O('設定を開く')+' を押し、「おとじまく」を<b>オン</b>にして戻る',
 'もう一度 '+B('表示テスト（約20秒）')+' を押し、すぐに動画アプリの再生画面へ切り替える',
 '<b>見本の字幕が動画の上に重なれば成功</b><small>使い方Bだけなら、スマホの「重ねて表示」は要りません</small>',
 B('性能テスト')+' を押し、1分ほど待つ<small>「10秒のセリフを約○秒で処理しました」が<b>5秒未満</b>なら使えます</small>',
 'マイクの許可は、字幕を始める時に出る。'+O('アプリの使用時のみ')+' を選ぶ')
 +'</div><div class="panel"><h3>Android 15以上で、オンにできない時</h3><p>「アプリはアクセスを拒否されました」と出たら、先に次の操作をします。</p>'+steps(
 'スマホの '+path('設定','アプリ','おとじまく')+' を開く','右上の <span class="os">︙</span> を押す',O('制限付き設定を許可')+' を押す','左の手順1に戻る')
 +'<p class="sm">Googleは、信頼できるアプリだけに許可するよう案内しています。配布ページ以外から入手した「おとじまく」には、許可しないでください。</p></div></div>')
# 6
slide('スマホ','使い方A：スマホの動画に字幕を出す','<div class="cols c64"><div>'+steps(
 '<b>スマホのスピーカーから音を出す</b><small>Bluetoothのイヤホンや補聴器は、つながない状態にします</small>',
 '「おとじまく」で、動画に合わせて選ぶ<div class="pick"><p>'+B('効果音＋セリフ')+'<span>字幕のない動画</span></p><p>'+B('効果音だけ')+'<span>公式の字幕がある動画</span></p></div>',
 '「状態」の <b>マイク音量 ■■□□□</b> が、音に合わせて動くか確かめる<small>□だけの時は、音が届いていません</small>',
 'U-NEXTなどで動画を再生する',
 '見終わったら「おとじまく」に戻り、一番下の '+B('停止する')+' を押す')
 +'</div><div class="phones">'+phone(app(('st','状態： 聞き取り中　マイク音量 ■■□□□'),('h','この端末だけで使う'),('b','表示テスト（約20秒）'),('b','性能テスト'),('f','効果音＋セリフ（字幕のない動画）'),('b','効果音だけ（公式字幕がある動画）'),('m','マイク： 内蔵マイク')))+'<p class="cap">画面のイメージ</p></div></div>')
# 7
slide('TV','TVに入れる方法1：スマホから送る','<div class="cols c64"><div>'+steps(
 'スマホで4ページの手順1〜2を行い、<code>otojimaku-android.apk</code> をダウンロードしておく',
 'スマホとTVの両方で、Google Playから <b>「Send files to TV」</b> を入れる<small>別の会社の無料アプリです。スマホとTVは同じWi-Fiにつなぎます</small>',
 'TVで「Send files to TV」を開き、'+O('Receive（受信）')+' を選ぶ',
 'スマホで開いて '+O('Send（送信）')+' を選び、APKファイル、TVの名前の順に選ぶ',
 'TVに届いたファイルを開く。確認が出たら '+O('設定')+' でこのアプリの許可をオンにし、戻って '+O('インストール')+' を選ぶ')
 +'</div><div>'+note('<b>TVの空き容量が足りない時</b>使い方Bだけなら、TVには軽量版 <code>otojimaku-tv-light.apk</code>（約10MB）を入れます。スマホには通常版を、<b>同じ版の番号</b>でそろえて入れます。')
 +note('<b>うまくいかない時</b>・ファイルを開けない<br>・許可の画面が出ない<br>・「重ねて表示」をオンにできない<br>このどれかなら、次のページの方法2で入れます。許可まで一度に終わります。','warn')+'</div></div>')
# 8
cmd=lambda c,t:f'<div class="cmd"><code>{c}</code><small>{t}</small></div>'
slide('TV','TVに入れる方法2：Macから入れる','<div class="cols c55"><div><h3>TVの準備</h3>'+steps(
 path('設定','システム','デバイス情報')+' の <b>「Android TV OS ビルド」を7回</b>押す',
 path('システム','開発者向けオプション')+' で '+O('USBデバッグ')+' をオンにする',
 path('設定','ネットワークとインターネット')+' でWi-Fiを選び、<b>IPアドレス</b>を控える')
 +'</div><div><h3>Macの準備</h3>'+steps('<a href="https://developer.android.com/tools/releases/platform-tools">SDK Platform-Tools（Mac版）</a>をダウンロードし、「ダウンロード」フォルダに展開する','<a href="https://github.com/Takumihiramatsu/otojimaku/releases/latest">配布ページ</a>の <code>otojimaku-android.apk</code> も「ダウンロード」フォルダに置く',start=4)
 +'</div></div><div><h3>Macの「ターミナル」で、1行ずつ順に実行する</h3><div class="term">'
 +cmd('cd ~/Downloads/platform-tools','フォルダへ移動')
 +cmd('./adb connect <u>192.168.1.20</u>','下線は、控えたIPアドレスに変える。TVに確認が出たら許可')
 +cmd('./adb install -r ~/Downloads/otojimaku-android.apk','アプリを入れる。数分かかることがある')
 +cmd('./adb shell appops set jp.otojimaku.app SYSTEM_ALERT_WINDOW allow','「重ねて表示」を許可')
 +cmd('./adb shell cmd notification allow_listener jp.otojimaku.app/jp.otojimaku.app.MediaAccess','15ページの調査で使う許可')
 +cmd('./adb disconnect','終わり')
 +'</div></div>'+note('<b>終わったら、TVのUSBデバッグをオフに戻します</b>つながらない時は、開発者向けオプションの「ワイヤレス デバッグ」でペア設定コードを出し、<code>./adb pair IP:ポート</code> を先に実行します。','warn'))
# 9
slide('TV','TVで2つのテストをして、使い方を決める','<div class="cols c55"><div><h3>テスト1　字幕がU-NEXTに重なるか</h3><p>'+B('表示テスト（約20秒）')+' を押し、すぐにU-NEXTの再生画面へ切り替えます。見本の字幕が見えれば成功です。</p><p class="sm">最初は許可の画面が出ます。「おとじまく」をオンにして戻り、もう一度押します。</p>'
 +'<h3>テスト2　TVの速さが足りるか</h3><p>'+B('性能テスト')+' を押し、1分ほど待ちます。「10秒のセリフを約○秒で処理しました」と出ます。</p>'
 +tbl(['結果','使い方'],[['2秒未満','<b>BでもCでも快適</b>'],['2〜5秒','<b>B</b>がおすすめ。Cは文字が遅れることがある'],['5秒以上','<b>B</b>（聞き取りをスマホに任せる）']],'res')
 +'</div><div><figure><div class="tv real"><div class="scr"><img src="home.png"></div><div class="leg"></div></div><figcaption>TVの「おとじまく」。リモコンの上下と決定で操作します</figcaption></figure>'
 +note('<b>USBマイクは、2つのテストの後で</b>字幕が重ならない機種では、マイクを買っても使えません。その時は、Mac版をHDMIケーブルでTVに映す方法を使います。','warn')+'</div></div>')
# 10
slide('TV ＋ スマホ','使い方B：スマホで聞いて、TVに字幕を出す','<div class="cols c55 even"><div class="panel"><h3>① TVでの操作</h3>'+steps(
 B('スマホで聞き取った字幕を表示する')+' を押す','ボタンの下に出る<b>8桁の合言葉</b>を見る<div class="mini"><p class="b">スマホで聞き取った字幕を表示する</p><p>スマホに入れる番号　<b>合言葉 1234 5678</b>　<span class="nb">TVのIP 192.168.1.20</span></p></div><small>数字は例です。TVごとに違います</small>','ホームに戻り、U-NEXTで動画を再生する')
 +'</div><div class="panel"><h3>② スマホでの操作</h3>'+steps(
 B('効果音＋セリフを聞き取って、TVへ送る')+' を押す<small>公式の字幕がある動画では「効果音だけを聞き取って…」</small>','TVの<b>合言葉</b>を入れて '+O('開始')+' を押す<small>「TVのIP」は、字幕が届かない時だけ入れます</small>','スマホを<b>TVのスピーカーの近く</b>に置く<small>マイクの穴（多くは下の端）をTVに向けます。長い作品では充電しながら使います</small>',start=4)
 +'</div></div><div class="two">'+note('<b>止める時</b>スマホとTVの両方で、一番下の '+B('停止する')+' を押します。')+note('<b>送るのは文字だけです</b>音はスマホの外に出ません。文字は合言葉で暗号化して、家のWi-Fiの中だけで送ります。')+'</div>')
# 11
slide('TV','使い方C：TVだけで字幕を出す','<div class="cols c64"><div>'+steps(
 'USBマイクをTVのUSB端子に挿し、<b>TVのスピーカーの近く</b>に置く',
 '「おとじまく」の画面に <b>「マイク： USBマイク」</b> と出るか確かめる<small>「見つかりません」と出たら、挿し直すか、別のUSB端子に挿します</small>',
 '動画に合わせて選ぶ<div class="pick"><p>'+B('効果音＋セリフ')+'<span>字幕のない動画</span></p><p>'+B('効果音だけ')+'<span>公式の字幕がある動画（U-NEXTは「日本語［ガイド］」も選ぶ）</span></p></div>',
 'ホームに戻り、動画を再生する。字幕は重なったまま出続ける',
 '見終わったら '+B('停止する')+' を押す')
 +'</div><div>'+tv(SC+caps([('雷','ごろごろ')],[('A','近くに落ちたみたいだ'),('B','急いで戻ろう')]),'mid')+'<p class="cap">字幕のイメージ</p>'
 +note('<b>使えないマイク</b>TVのリモコンのマイクと、補聴器のマイクは使えません。USB接続のマイクだけに対応しています。')+'</div></div>')
# 12
AR='<svg class="ar" viewBox="0 0 60 24"><path d="M2 12h50M42 3l12 9-12 9" fill="none" stroke="#141B2B" stroke-width="3"/></svg>'
slide('共通','補聴器を使う時は、スピーカーからも音を出す','<div class="flow"><div class="nd">TV</div><div class="br"><div>'+AR+'<div class="nd a">Bluetoothの補聴器</div><span>自分が聞く音</span></div><div>'+AR+'<div class="nd b">TVのスピーカー</div>'+AR+'<div class="nd b">スマホかUSBマイク</div>'+AR+'<div class="nd c">字幕</div></div></div></div>'
 +'<div class="cols c55 even"><div class="panel"><h3>TV（使い方B・C）</h3>'+steps(
 path('設定','ディスプレイとサウンド','オーディオ出力')+' を開く','<b>「Bluetooth ＋ 内蔵スピーカー」</b>を選ぶ')
 +'<p class="sm">TCLの案内にある設定です。機種によって、名前が違う場合や、項目がない場合があります。ない時は、音をTVのスピーカーだけに出し、補聴器のマイクで聞きます。</p></div>'
 +'<div class="panel"><h3>スマホ（使い方A）</h3><p>多くのスマホは、Bluetoothとスピーカーの両方から同時に音を出せません。補聴器とのBluetooth接続を切り、スピーカーの音を補聴器のマイクで聞きます。</p><p class="sm">補聴器だけに音を出して見たい時は、<b>Mac版</b>を使います。動画の音を直接受け取るので、スピーカーの音は要りません。</p></div></div>')
# 13
slide('共通','字幕の見方','<div class="cols c64"><div class="anat">'+tv(SC+caps([('雨','ざあざあ'),('車','ぶおん')],[('A','雨が降ってきたね'),('B','急いで帰ろう'),('N','待って')]),'large')+'<p class="cap">字幕のイメージ。実際には、セリフはふつう2つまで出ます</p></div><div class="keys">'
 '<p><b>上：効果音</b>黄色が音の名前、白が音の様子です。爆発、サイレン、犬、車、水の音など18種類と音楽を出します。</p>'
 '<p><b>下：セリフ</b>話す人ごとに色が変わり、「話者A・B…」と付きます。役の名前は分かりません。</p>'
 '<p><b>白いセリフ</b>誰の声か、はっきりしない時です。</p>'
 '<p><b>最後の「…」</b>まだ話している途中です。話し終わると、正しい文字に直ります。</p></div></div>'
 +'<div class="two">'+note('<b>間違えることがあります</b>音楽が大きい場面、早口、2人が同時に話す場面、0.5秒ほどの短い返事は苦手です。対応は日本語だけです。','warn')+note('<b>音が鳴っても出ないことがあります</b>間違った効果音を出さないように、確かな時だけ表示します。')+'</div>')
# 14
slide('共通','見やすさを変える・更新する・削除する',tbl(['ボタン','選べる内容','使い分け'],[
 [B('文字の大きさ')+'','小／中／大／特大','TVから離れて見る時は「大」か「特大」'],
 [B('表示する場所')+'','左上／右上／中央上','効果音の場所。動画の文字と重なる時に変える'],
 [B('効果音の量')+'','主な音だけ／標準／多め','関係ない音が気になる時は「主な音だけ」']],'set')
 +note('<b>設定は、次に開始した時から変わります</b>変えた後は '+B('停止する')+' を押し、もう一度開始します。')
 +'<div class="cols c55 even"><div><h3>更新する</h3><p>配布ページから新しいAPKをダウンロードし、最初と同じ方法で入れます。上書きされ、設定は残ります。使い方Bでは、<b>スマホとTVの両方</b>を更新します。</p></div><div><h3>削除する</h3><p>'+path('設定','アプリ','おとじまく','アンインストール')+' を選びます。音や字幕のファイルは作らないので、ほかに消すものはありません。</p></div></div>')
# 15
slide('共通','マイクなしで使えるかを調べる（約1分）','<div class="cols c55"><div><p class="lead">動画アプリの音を直接受け取れれば、Mac版のように<b>先に字幕を作り、映像に合わせて出す</b>版を作れます。Android 10以上のスマホとTVで調べられます。</p>'+steps(
 '下のほうの '+B('Mac版と同じ方式が使えるか調べる')+' を押す',
 '出てくる許可の画面を、順に許可する<small>重ねて表示、マイク、通知へのアクセス、画面の共有。共有の範囲を聞かれたら「画面全体」を選びます。録画も録音もしません</small>',
 'U-NEXTで、セリフのある場面を<b>1分ほど再生</b>する',
 '左上に出た結果を<b>写真に撮り、Claudeに送る</b>')
 +'</div><div><figure><div class="res0">おとじまく：調査が終わりました<br>音の受け取り：受け取れる<br>再生位置：分かる（1分19秒）<br>位置の移動：できる<br>早送り：できる</div><figcaption>結果の例</figcaption></figure>'
 +tbl(['音','再生位置','次にすること'],[['受け取れる','分かる','マイクのいらない版を作る'],['受け取れない','分かる','Macで作った字幕を重ねる案を検討（先にU-NEXTへ確認）'],['受け取れない','分からない','MacをHDMIでTVにつなぐ']],'res')
 +'<p class="sm">動画アプリが音の受け取りを禁じている場合、その制限は回避しません。</p></div></div>')
# 16
slide('共通','困った時',tbl(['こんな時','すること'],[
 ['インストールできない','スマホは4ページの手順4を確かめる。TVは8ページの方法2で入れる'],
 ['「アクセスを拒否されました」と出る','5ページの「制限付き設定を許可」を行う'],
 ['許可の設定画面が開かない（TV）','8ページの、Macからの許可を行う'],
 ['字幕が1つも出ない','「マイク音量」が□だけなら、音が届いていない。スピーカーから音を出し、マイクを近づける'],
 ['TVに字幕が届かない（使い方B）','合言葉、同じWi-Fi、同じ版かを確かめる。それでも届かない時は、スマホに「TVのIP」を入れる'],
 ['セリフが遅れる、抜ける','性能テストが5秒以上なら、使い方Bにする'],
 ['途中で字幕が止まる（スマホ）',path('設定','アプリ','おとじまく','バッテリー')+' を「制限なし」にする'],
 ['関係ない音が出る','「効果音の量」を「主な音だけ」にする'],
 ['U-NEXTに字幕が重ならない','Mac版をHDMIケーブルでTVに映す。機種名をClaudeに知らせる']],'trb'))
# 17
slide('共通','守ることと、まだ確かめていないこと','<div class="cols c55 even"><div><h3>U-NEXTで使う時の条件</h3><p>U-NEXTからの回答（2026年12月28日に確認）で、次の範囲なら使えます。</p><ul class="dots"><li><b>契約した本人が、自分で見るためだけ</b>に使う</li><li>音、映像、字幕を<b>保存しない。人に渡さない</b></li><li><b>コピー防止の機能を回避しない</b></li></ul><p class="gap">「おとじまく」には、字幕を保存する機能も書き出す機能もありません。ほかの動画サイトでは、そのサイトの規約を確かめてください。</p></div>'
 '<div><h3>この手順書で確かめた範囲</h3>'+tbl(['内容','状況'],[
 ['字幕の表示、聞き取り、性能テスト','TVのエミュレーター（パソコン上の模擬TV、Android 12）で確認'],
 ['使い方BのTV側（受信と表示）','同じエミュレーターで確認'],
 ['TCLのTVとU-NEXTアプリ','<b>未確認</b>（9ページのテストで分かります）'],
 ['Androidスマホの実機','<b>未確認</b>'],
 ['設定画面の項目名','公開されている案内を基に記載。機種で違う場合あり']],'res wrap')
 +'</div></div>'+note('<b>最初に試した結果を、Claudeに送ってください</b>TVとスマホの機種名、表示テストの成否、性能テストの秒数、15ページの結果の4つです。機種に合わせて、手順とアプリを直します。')
 +'<p class="ref">参考：<a href="https://support.google.com/android/answer/12623953">Androidヘルプ「制限付き設定」</a>　<a href="https://www.androidauthority.com/android-sideloading-rules-developer-verification-global-3737188/">2027年1月からの変更（Android Authority）</a>　<a href="https://www.androidauthority.com/sideloading-apps-on-android-tv-1189896/">TVへのアプリの送り方（Android Authority）</a></p>')

css='''
@import "node_modules/@fontsource/biz-udpgothic/400.css";@import "node_modules/@fontsource/biz-udpgothic/700.css";@import "node_modules/@fontsource/biz-udgothic/400.css";
@page{size:1280px 720px;margin:0}*{box-sizing:border-box;margin:0;padding:0}
:root{--ink:#141B2B;--sub:#4A556B;--line:#CBD3E0;--soft:#EEF2F8;--amber:#FFC94A;--btn:#2A3242}
body{font:400 18px/1.6 "BIZ UDPGothic","Noto Sans CJK JP",sans-serif;color:var(--ink);-webkit-print-color-adjust:exact;font-feature-settings:"palt";word-break:auto-phrase;line-break:strict}
b,strong,h1,h2,h3,h6,th{font-weight:700}small{display:block;font-size:15px;line-height:1.5;color:var(--sub)}a{color:#1B4F9C}
.s{width:1280px;height:720px;position:relative;padding:40px 56px 48px;overflow:hidden;break-after:page;background:#fff;display:flex;flex-direction:column}
.s:last-child{break-after:auto}
header{display:flex;align-items:center;gap:18px;margin-bottom:22px}header h2{font-size:32px;line-height:1.3}
.tag{font-size:15px;font-weight:700;color:#fff;padding:4px 12px;border-radius:4px;white-space:nowrap;background:#3D4960}.tag.p{background:#0B6B63}.tag.t{background:#3D47A1}.tag.m{background:linear-gradient(90deg,#3D47A1 50%,#0B6B63 50%)}
main{flex:1;display:flex;flex-direction:column;gap:18px;min-height:0}
footer{position:absolute;left:56px;right:56px;bottom:16px;display:flex;justify-content:space-between;font-size:13px;color:var(--sub)}
h3{font-size:20px;margin-bottom:10px;line-height:1.4}h3:not(:first-child){margin-top:20px}
.cols{display:grid;gap:36px;align-items:start}.c55{grid-template-columns:1fr 1fr}.c64{grid-template-columns:1.55fr 1fr}.c46{grid-template-columns:1fr 1.25fr}.even{align-items:stretch}
.two{display:grid;grid-template-columns:1fr 1fr;gap:20px}
.steps{list-style:none;display:grid;gap:12px}.steps li{display:grid;grid-template-columns:34px 1fr;gap:12px;align-items:start}.steps .n{width:32px;height:32px;border-radius:50%;background:var(--amber);display:grid;place-items:center;font-size:18px;line-height:1}
.steps li>div{padding-top:2px}
.btn{display:inline-block;background:var(--btn);color:#fff;border-radius:6px;padding:1px 11px;font-size:.92em;line-height:1.6;font-weight:700}
.os{display:inline-block;border:1.5px solid #8390A8;border-radius:5px;padding:0 8px;font-size:.92em;line-height:1.55;background:#fff}
.path i{font-style:normal;color:var(--sub);margin:0 4px}
code{font-family:"BIZ UDGothic",ui-monospace,"DejaVu Sans Mono",monospace;font-size:.92em;background:var(--soft);padding:1px 6px;border-radius:4px}
.note{background:var(--soft);border-radius:8px;padding:13px 18px;font-size:17px;line-height:1.55}.note b:first-child{display:block;font-size:18px}.note.warn{background:#FFF1CC}
.cols>div>.note{margin-top:16px}.panel{border:1.5px solid var(--line);border-radius:10px;padding:18px 22px}
.dots{list-style:none;display:grid;gap:9px}.dots li{padding-left:20px;position:relative}.dots li:before{content:"";position:absolute;left:2px;top:11px;width:8px;height:8px;border-radius:50%;background:var(--ink)}
.sm{font-size:15.5px;line-height:1.55;color:var(--sub);margin-top:10px}p+p{margin-top:8px}.lead{margin-bottom:14px}
table{width:100%;border-collapse:collapse;font-size:17px;line-height:1.5}th{text-align:left;background:var(--ink);color:#fff;padding:8px 14px;font-size:16px}td{padding:9px 14px;border-bottom:1px solid var(--line);vertical-align:top}
.cmp td,.cmp th{font-size:18px;padding:11px 16px}.cmp td:first-child{font-weight:700;width:17%}.cmp td:nth-child(3){background:#FFF7E0}.cmp th:nth-child(3){background:var(--amber);color:var(--ink)}.cmp td{width:27.6%}
.trb td{padding:8.5px 14px}.trb td:first-child{font-weight:700;width:33%}.set td:first-child{width:22%}._{}.res td:not(:last-child){white-space:nowrap}.wrap td{white-space:normal!important}.res td{padding:7px 12px;font-size:16px}.res th{padding:5px 12px;font-size:15px}h3+p+.res,p+.res{margin-top:12px}
.legend p{display:flex;gap:12px;align-items:center;margin:0 0 8px}.legend span:last-child{font-size:16px}
.pick{display:grid;gap:6px;margin-top:8px}.pick p{display:flex;gap:12px;align-items:center;margin:0}.pick span:last-child{font-size:16px}
.qr{text-align:center}.qr .code{width:196px;margin:0 auto 14px;padding:14px;border:1.5px solid var(--line);border-radius:10px}.qr svg{display:block;width:100%}.qr p{line-height:1.5}
.tv{width:100%}.tv .scr{position:relative;aspect-ratio:16/9;border:8px solid #0B0F18;border-radius:8px;overflow:hidden;background:#10141C}.tv .leg{width:34%;height:9px;background:#0B0F18;margin:0 auto;border-radius:0 0 6px 6px}.tv img{width:100%;height:100%;object-fit:cover;object-position:top;display:block}
.bg{position:absolute;inset:0;width:100%;height:100%}
.snd,.lin{position:absolute;display:flex;flex-direction:column;gap:5px;font-weight:700;color:#fff}.snd{left:4%;top:6%;align-items:flex-start}.lin{left:0;right:0;bottom:5%;align-items:center}.snd span,.lin span{background:rgba(0,0,0,.74);border-radius:6px;padding:2px 12px}.snd em,.lin em{font-style:normal;font-size:.68em;margin-right:8px}.snd em{color:var(--amber)}.sA{color:#FFE066}.sB{color:#7DD3FC}
.big .snd,.big .lin{font-size:25px}.mid .snd,.mid .lin{font-size:17px}.large .snd,.large .lin{font-size:25px}.anat .tv{width:96%}
.keys{display:grid;gap:15px}.keys p{margin:0;font-size:17px;line-height:1.55}.keys b{display:block;font-size:19px}
.cap,figcaption{text-align:center;font-size:14.5px;color:var(--sub);margin-top:8px!important}
.phones{display:flex;flex-direction:column;align-items:center}.phone{width:262px;border:9px solid #0B0F18;border-radius:28px;overflow:hidden;background:#10141C}.phone .scr{height:416px}
.app{padding:18px 16px;color:#fff}.app h6{font-size:22px;font-weight:400;margin-bottom:10px}.app p{margin:0 0 8px;line-height:1.45}.app .st{color:var(--amber);font-size:14.5px}.app .h{color:#C6CCD8;font-size:13.5px;margin-top:12px}.app .b{background:var(--btn);border-radius:7px;padding:11px 8px;text-align:center;font-size:14.5px}.app .f{background:var(--amber);color:#10141C;font-weight:700}.app .m{font-size:14.5px;margin-top:12px}
.term{display:grid;gap:8px;background:#10141C;border-radius:10px;padding:16px 20px}.cmd{display:grid;grid-template-columns:1fr 372px;gap:18px;align-items:baseline}.cmd code{white-space:nowrap;background:none;color:#fff;padding:0;font-size:15.5px;display:block;line-height:1.5}.cmd small{color:#A9B4C8;font-size:14px;line-height:1.4}.cmd u{color:var(--amber);text-decoration-thickness:1.5px;text-underline-offset:3px}
.mini{background:#10141C;color:#fff;border-radius:7px;padding:10px 14px;margin-top:8px;font-size:14.5px}.mini p{margin:0}.mini .b{background:var(--btn);border-radius:6px;text-align:center;padding:5px;margin-bottom:6px}.mini b{color:var(--amber);font-size:16px}.gap{margin-top:14px}.ref{font-size:13.5px;color:var(--sub)}.panel>p+.steps{margin-top:12px}.shot{display:block;width:100%;border-radius:6px;margin-top:8px}.res0{background:#4A4F59;color:#fff;font-weight:700;border-radius:8px;padding:12px 20px;width:fit-content;margin:0 auto;line-height:1.6}figure{margin-bottom:12px}p+.dots{margin:10px 0}.nb{white-space:nowrap}.probe{display:block;width:64%;margin:0 auto;border-radius:8px;border:1px solid var(--line)}
.flow{display:flex;align-items:center;gap:20px;background:var(--soft);border-radius:10px;padding:18px 26px}.br{display:grid;gap:12px;flex:1}.br>div{display:flex;align-items:center;gap:14px}.ar{width:44px;flex:none}.nd{background:#fff;border:2px solid var(--ink);border-radius:8px;padding:7px 18px;font-weight:700;white-space:nowrap}.nd.b{background:var(--amber)}.nd.c{background:var(--ink);color:#fff}.br span{color:var(--sub);font-size:16px}
.set+.note{margin:0}
.coverpage{background:#10141C;color:#fff;padding:0}.cover{display:grid;grid-template-columns:480px 1fr;gap:44px;align-items:center;height:720px;padding:0 60px 0 72px}.cover h1{font-size:62px;line-height:1.25}.sub{font-size:30px;margin-top:22px;color:var(--amber);font-weight:700}.meta{margin-top:44px;font-size:17px;line-height:1.9;color:#C6CCD8}.cover .tv .scr{border-color:#2A3242}.cover .leg{background:#2A3242}
'''
h='<!DOCTYPE html><html lang="ja"><meta charset="utf-8"><title>おとじまく Android版 インストールと使い方</title><style>'+css+'</style><body>'
for i,(tag,title,body,cls) in enumerate(S,1):
    if cls=='coverpage':h+=f'<section class="s coverpage">{body}</section>';continue
    k={'スマホ':'p','TV':'t','TV ＋ スマホ':'m'}.get(tag,'')
    h+=f'<section class="s"><header><span class="tag {k}">{tag}</span><h2>{title}</h2></header><main>{body}</main><footer><span>おとじまく Android版　{VER}</span><span>{i}</span></footer></section>'
h=h.replace('U-NEXT','<span class="nb">U-NEXT</span>');h=re.sub(r'</span> (を(?:押す|開く|選ぶ|押し、|選びます。))',r'</span> <span class="nb">\1</span>',h);open('manual.html','w').write(h+'</body></html>')
print(len(S))
