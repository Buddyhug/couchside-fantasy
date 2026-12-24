/**
 * The page that fixes a song's words and their timing (GET /sing/words), opened from the code the TV shows.
 * One self-contained page, as the guests' page is. Everything shown from a song is set as text.
 */
export function wordsPage(): string {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<title>Fix the words</title>
<style>
*{box-sizing:border-box}
body{margin:0;min-height:100vh;background:#1d2029;color:#fff;font:600 16px/1.35 Quicksand,"Nunito Sans",system-ui,-apple-system,sans-serif}
main{max-width:560px;margin:0 auto;padding:22px 18px 130px;display:flex;flex-direction:column;gap:14px}
h1{margin:2px 0 0;font-size:26px;line-height:32px}
.sub{color:#cfccd6;font-size:13px}
.card{padding:14px 16px;border-radius:22px;background:rgba(255,255,255,.11)}
input{width:100%;min-height:46px;padding:0 14px;border:0;border-radius:14px;background:rgba(255,255,255,.14);color:#fff;font:inherit;font-size:16px}
input:focus,button:focus-visible{outline:3px solid #f4ead9}
button{min-height:44px;padding:0 16px;border:0;border-radius:999px;font:inherit;font-weight:700;cursor:pointer;background:rgba(255,255,255,.14);color:#fff;font-size:14px}
button:disabled{opacity:.5}
.primary{background:#f4ead9;color:#211d18;font-size:16px}
ol{list-style:none;margin:0;padding:0}
.song{width:100%;text-align:left;border-radius:14px;padding:10px 14px;margin-bottom:8px}
.t{display:block;font-weight:700;overflow:hidden;text-overflow:ellipsis}
.line{padding:12px 0;border-bottom:1px solid rgba(255,255,255,.1)}
.line.on input{background:rgba(60,240,160,.28)}
.row{display:flex;align-items:center;gap:8px;margin-top:8px}
.row button{padding:0 12px}
.time{min-width:62px;text-align:center;font-variant-numeric:tabular-nums;color:#cfccd6}
.gap{flex:1}
.bar{position:fixed;left:0;right:0;bottom:0;padding:12px 18px calc(12px + env(safe-area-inset-bottom));background:#262a35;box-shadow:0 -6px 24px rgba(0,0,0,.35)}
.bar div{max-width:560px;margin:0 auto}
.msg{font-size:14px;min-height:19px;margin-top:8px!important;color:#ffb4a8}
.msg.ok{color:#7df5c1}
[hidden]{display:none!important}
</style>
</head>
<body>
<main>
<section id="pick">
<div class="sub">Couchside karaoke</div>
<h1>Fix the words</h1>
<input id="q" placeholder="Find a song" aria-label="Find a song" autocomplete="off" style="margin:14px 0">
<ol id="songs"></ol>
<div class="msg" id="pickMsg" role="alert"></div>
</section>
<section id="edit" hidden>
<button id="back" type="button">All songs</button>
<h1 id="title" style="margin-top:12px"></h1>
<div class="sub" id="about"></div>
<div class="card" style="margin-top:14px">
<div class="sub">Every line, in seconds</div>
<div class="row"><button type="button" data-all="-500">0.5 sooner</button><button type="button" data-all="-100">0.1 sooner</button><button type="button" data-all="100">0.1 later</button><button type="button" data-all="500">0.5 later</button></div>
</div>
<ol id="lines"></ol>
<button id="add" type="button" style="margin-top:14px">Add a line at the end</button>
</section>
</main>
<div class="bar" id="bar" hidden>
<div class="row" style="margin-top:0"><button id="play" type="button">Play</button><span class="time" id="clock">0:00.0</span><span class="gap"></span><button id="save" class="primary" type="button">Save</button></div>
<div class="msg" id="msg" role="status"></div>
</div>
<audio id="audio" preload="none"></audio>
<script>
(function(){
var key=location.hash.slice(1);
var $=function(id){return document.getElementById(id)};
var audio=$('audio'),song=null,version='',lines=[],dirty=false,searchTimer=null,asked=0;
function api(method,path,body){
  var h={'X-Words-Key':key};if(body)h['Content-Type']='application/json';
  return fetch(path,{method:method,headers:h,body:body?JSON.stringify(body):undefined}).then(function(r){
    return r.json().catch(function(){return {}}).then(function(j){if(!r.ok)throw new Error(j.message||'Something went wrong.');return j;});
  });
}
function clock(ms){var t=Math.round(ms/100);return Math.floor(t/600)+':'+('0'+Math.floor(t/10)%60).slice(-2)+'.'+t%10;}
function el(tag,cls,text){var e=document.createElement(tag);if(cls)e.className=cls;if(text)e.textContent=text;return e;}
function button(text,label,act){var b=el('button','',text);b.type='button';b.setAttribute('aria-label',label);b.addEventListener('click',act);return b;}
function say(text,ok){$('msg').textContent=text;$('msg').className=ok?'msg ok':'msg';}
function find(){
  var mine=++asked;
  api('GET','/sing/words/songs?q='+encodeURIComponent($('q').value.trim())).then(function(j){
    if(mine!==asked)return;
    var ol=$('songs');ol.textContent='';$('pickMsg').textContent=j.songs.length?'':'No song matches.';
    j.songs.forEach(function(s){
      var li=el('li'),b=el('button','song');b.type='button';
      b.appendChild(el('span','t',s.title));
      b.appendChild(el('span','sub',(s.artist?s.artist+' · ':'')+(s.auto?'Automatic words':s.lyrics?'Your lyrics file':'No lyrics file')));
      b.addEventListener('click',function(){open(s)});li.appendChild(b);ol.appendChild(li);
    });
  }).catch(function(e){$('pickMsg').textContent=e.message});
}
function open(s){
  $('pickMsg').textContent='';
  api('GET','/sing/words/'+encodeURIComponent(s.id)).then(function(j){
    song=j.song;version=j.version;dirty=false;
    lines=j.lines.map(function(l,i){return {from:i,startMs:l.startMs,text:l.text,timed:j.synced}});
    $('title').textContent=song.title;
    $('about').textContent=!lines.length?'No words found. Play the song, and add each line as it starts.':
      !j.synced?'These words have no times. Play the song, and press Now on each line as it starts.':
      j.source==='auto'?'Written automatically from the singer\\u2019s voice.':j.source==='lrclib'?'From LRCLIB. Saving makes your own copy.':'From your lyrics file.';
    audio.src='/sing/words/'+encodeURIComponent(song.id)+'/media?key='+encodeURIComponent(key);
    say('');draw();$('pick').hidden=true;$('edit').hidden=$('bar').hidden=false;scrollTo(0,0);
  }).catch(function(e){$('pickMsg').textContent=e.message;scrollTo(0,document.body.scrollHeight)});
}
function changed(){dirty=true;say('');}
function move(l,ms){l.startMs=Math.max(0,l.startMs+ms);l.timed=l.timed||l.startMs>0;changed();}
function draw(){
  var ol=$('lines');ol.textContent='';
  lines.forEach(function(l){
    var li=el('li','line');l.li=li;
    var box=el('input');box.value=l.text;box.maxLength=300;box.setAttribute('aria-label','Words');
    box.addEventListener('input',function(){l.text=box.value;changed()});
    var time=el('span','time',clock(l.startMs));l.time=time;
    var show=function(){time.textContent=clock(l.startMs)};
    var row=el('div','row');
    row.appendChild(button('\\u25B6','Play from this line',function(){audio.currentTime=l.startMs/1000;play()}));
    row.appendChild(button('\\u2212','0.1 seconds sooner',function(){move(l,-100);show()}));
    row.appendChild(time);
    row.appendChild(button('+','0.1 seconds later',function(){move(l,100);show()}));
    row.appendChild(button('Now','Starts where the song is now',function(){l.startMs=Math.round(audio.currentTime*1000);l.timed=true;changed();show()}));
    row.appendChild(el('span','gap'));
    row.appendChild(button('Remove','Remove this line',function(){lines.splice(lines.indexOf(l),1);changed();draw()}));
    li.appendChild(box);li.appendChild(row);ol.appendChild(li);
  });
}
function play(){audio.play().catch(function(){say('This phone can\\u2019t play that kind of file. You can still fix the words.')});}
$('play').addEventListener('click',function(){if(audio.paused)play();else audio.pause()});
audio.addEventListener('play',function(){$('play').textContent='Pause'});
audio.addEventListener('pause',function(){$('play').textContent='Play'});
setInterval(function(){
  if($('bar').hidden)return;
  var at=audio.currentTime*1000,on=null;$('clock').textContent=clock(at);
  lines.forEach(function(l){if(l.startMs<=at&&(!on||l.startMs>=on.startMs))on=l});
  lines.forEach(function(l){if(l.li)l.li.classList.toggle('on',l===on&&at>0)});
},100);
document.querySelectorAll('[data-all]').forEach(function(b){b.addEventListener('click',function(){
  var ms=Number(b.dataset.all);lines.forEach(function(l){if(!l.timed)return;move(l,ms);l.time.textContent=clock(l.startMs)});
})});
$('add').addEventListener('click',function(){lines.push({startMs:Math.round(audio.currentTime*1000),text:'',timed:true});changed();draw();lines[lines.length-1].li.querySelector('input').focus();});
$('save').addEventListener('click',function(){
  $('save').disabled=true;say('');
  // A line without a time yet stays behind the one before it, so half-timed words keep their order.
  var last=null,left=0;
  if(lines.some(function(l){return l.timed}))lines.forEach(function(l){if(l.timed)last=l.startMs;else{left++;l.startMs=last===null?0:last+=10;}});
  api('PUT','/sing/words/'+encodeURIComponent(song.id),{version:version,lines:lines.map(function(l){return {from:l.from,startMs:l.startMs,text:l.text}})}).then(function(){
    return api('GET','/sing/words/'+encodeURIComponent(song.id));
  }).then(function(j){
    version=j.version;dirty=false;var was=lines.filter(function(l){return l.text.trim()});lines=j.lines.map(function(l,i){return {from:i,startMs:l.startMs,text:l.text,timed:!left||!!(was[i]&&was[i].timed)}});
    $('about').textContent='From your lyrics file.';draw();say(left?'Saved. '+left+(left===1?' line still needs its time.':' lines still need their times.'):'Saved. The TV uses these the next time the song starts.',true);
  }).catch(function(e){say(e.message)}).then(function(){$('save').disabled=false});
});
$('back').addEventListener('click',function(){
  if(dirty&&$('msg').textContent!==LEAVE){say(LEAVE);return;}
  audio.pause();$('edit').hidden=$('bar').hidden=true;$('pick').hidden=false;find();
});
var LEAVE='You have changes that aren\\u2019t saved. Press All songs again to drop them.';
$('q').addEventListener('input',function(){clearTimeout(searchTimer);searchTimer=setTimeout(find,250)});
find();
})();
</script>
</body>
</html>`;
}
