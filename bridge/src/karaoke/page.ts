/**
 * The page guests open on their phones (GET /sing): join with the room code on the TV, add songs, see the queue.
 * One self-contained page: no outside fonts, scripts or images. Everything shown from the queue is set as text.
 */
export function guestPage(): string {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<title>Couchside karaoke</title>
<style>
*{box-sizing:border-box}
body{margin:0;min-height:100vh;background:#1d2029;color:#fff;font:600 16px/1.35 Quicksand,"Nunito Sans",system-ui,-apple-system,sans-serif;
background-image:radial-gradient(320px 320px at 10% 5%,#1f4a5c 0,transparent 70%),radial-gradient(360px 360px at 95% 60%,#4a2850 0,transparent 70%)}
main{max-width:480px;margin:0 auto;padding:22px 18px 40px;display:flex;flex-direction:column;gap:14px}
h1{margin:2px 0 0;font-size:26px;line-height:32px}
.sub{color:#cfccd6;font-size:13px}
.card{padding:16px 18px;border-radius:22px;background:rgba(255,255,255,.11)}
.turn{background:rgba(60,240,160,.16)}
.turn .sub{color:#7df5c1}
label{display:block;font-size:14px;color:#cfccd6;margin:10px 0 6px}
input{width:100%;min-height:48px;padding:0 16px;border:0;border-radius:999px;background:rgba(255,255,255,.14);color:#fff;font:inherit;font-size:17px}
input:focus{outline:3px solid #f4ead9}
button{min-height:48px;padding:0 20px;border:0;border-radius:999px;font:inherit;font-weight:700;cursor:pointer}
.primary{background:#f4ead9;color:#211d18;width:100%;margin-top:14px}
.small{min-height:40px;padding:0 14px;background:rgba(255,255,255,.14);color:#fff;font-size:14px}
ol{list-style:none;margin:6px 0 0;padding:0}
li{display:flex;align-items:center;gap:12px;padding:10px 0;border-bottom:1px solid rgba(255,255,255,.08)}
li:last-child{border-bottom:0}
.dot{flex:none;width:36px;height:36px;border-radius:50%;display:flex;align-items:center;justify-content:center;font-size:13px;font-weight:700}
.grow{flex:1;min-width:0}
.t{display:block;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.mine .t{color:#7df5c1}
.err{color:#ffb4a8;font-size:14px;min-height:18px;margin-top:8px}
[hidden]{display:none!important}
</style>
</head>
<body>
<main>
<section id="join" hidden>
<div class="sub">Couchside karaoke</div>
<h1>Join the party</h1>
<form id="joinForm" class="card" style="margin-top:14px">
<label for="code">Room code on the TV</label>
<input id="code" inputmode="numeric" pattern="[0-9]{4}" maxlength="4" autocomplete="off" required>
<label for="name">Your name</label>
<input id="name" maxlength="24" autocomplete="nickname" required>
<button class="primary" type="submit">Join</button>
<div class="err" id="joinErr" role="alert"></div>
</form>
</section>
<section id="room" hidden style="display:flex;flex-direction:column;gap:14px">
<div><div class="sub" id="roomLine"></div><h1 id="hello"></h1></div>
<div class="card turn" id="turnCard"><div class="sub" id="turnLine"></div><div class="t" id="turnSong" style="font-size:18px"></div></div>
<form id="addForm" class="card">
<div class="sub">Add a song</div>
<label for="title">Song</label>
<input id="title" maxlength="120" autocomplete="off" required>
<ol id="results" aria-label="Songs on the list"></ol>
<button id="yt" class="small" type="button" style="width:100%;margin-top:8px" hidden>Find karaoke videos on YouTube</button>
<button id="official" class="small" type="button" style="width:100%;margin-top:8px" hidden>Official music video + lyrics</button>
<ol id="videos" aria-label="YouTube videos"></ol>
<label for="artist">Artist (if you know it)</label>
<input id="artist" maxlength="120" autocomplete="off">
<button class="primary" type="submit">Add as typed</button>
<div class="err" id="addErr" role="alert"></div>
</form>
<div class="card"><div class="sub">Singing now</div><ol id="now"></ol><div class="sub" style="margin-top:10px">Up next</div><ol id="queue"></ol></div>
</section>
</main>
<script>
(function(){
var COLORS=['#d9644a','#3f8fd8','#a35cc9','#3aa676','#c9833a','#c94f7c','#4fb0b8','#8a8f3a'];
var params=new URLSearchParams(location.search);
var code=(params.get('room')||'').replace(/\\D/g,'').slice(0,4);
var key=function(c){return 'couchside-sing-'+c};
var token=code?localStorage.getItem(key(code)):null;
var timer=null;
var $=function(id){return document.getElementById(id)};
function show(which){$('join').hidden=which!=='join';$('room').hidden=which!=='room';}
function api(method,path,body){
  // No content type without a body: the bridge refuses an empty JSON body, and Remove sends none.
  var h={};if(body)h['Content-Type']='application/json';if(token)h['X-Guest-Token']=token;
  return fetch(path,{method:method,headers:h,body:body?JSON.stringify(body):undefined}).then(function(r){
    return r.json().catch(function(){return {}}).then(function(j){if(!r.ok){var e=new Error(j.message||'Something went wrong.');e.status=r.status;throw e;}return j;});
  });
}
function initials(n){return n.split(' ').filter(Boolean).slice(0,2).map(function(w){return w[0]}).join('').toUpperCase()}
function row(e,me,removable){
  var li=document.createElement('li');if(e.singerId===me.id)li.className='mine';
  var d=document.createElement('span');d.className='dot';d.style.background=COLORS[e.singerColor%COLORS.length];d.textContent=initials(e.singerName);
  var g=document.createElement('span');g.className='grow';
  var t=document.createElement('span');t.className='t';t.textContent=e.title+(e.artist?' · '+e.artist:'');
  var s=document.createElement('span');s.className='sub';s.textContent=(e.singerId===me.id?'You':e.singerName)+(e.source==='request'?' \u00b7 to be found on the TV':'');
  g.appendChild(t);g.appendChild(s);li.appendChild(d);li.appendChild(g);
  if(removable&&e.singerId===me.id){var b=document.createElement('button');b.className='small';b.type='button';b.textContent='Remove';
    b.addEventListener('click',function(){api('DELETE','/sing/queue/'+encodeURIComponent(e.id)+'?code='+code).then(render).catch(fail)});li.appendChild(b);}
  return li;
}
function render(data){
  var me=data.me,room=data.room;
  $('roomLine').textContent='Couchside karaoke · room '+room.code;
  $('hello').textContent='Hi, '+me.name;
  var now=$('now');now.textContent='';
  if(room.current){now.appendChild(row(room.current,me,false));}else{var li=document.createElement('li');li.className='sub';li.textContent='Nobody yet';now.appendChild(li);}
  var q=$('queue');q.textContent='';
  room.queue.forEach(function(e){q.appendChild(row(e,me,true))});
  if(!room.queue.length){var li2=document.createElement('li');li2.className='sub';li2.textContent='The queue is empty. Add a song!';q.appendChild(li2);}
  var mine=-1;for(var i=0;i<room.queue.length;i++){if(room.queue[i].singerId===me.id){mine=i;break;}}
  var singing=room.current&&room.current.singerId===me.id;
  $('turnCard').hidden=!singing&&mine<0;
  if(singing){$('turnLine').textContent='You are singing now!';$('turnSong').textContent=room.current.title;}
  else if(mine>=0){$('turnLine').textContent=mine===0?'You are up next':(mine+1)+(mine===1?'nd':mine===2?'rd':'th')+' in the queue';$('turnSong').textContent=room.queue[mine].title;}
  show('room');
}
function fail(err){
  // The queue moved on under this phone (a song started, or the TV took it off): show it as it is now.
  if(err.status===409&&token)poll();
  if(err.status===401||err.status===404){localStorage.removeItem(key(code));token=null;startJoin(err.status===404?err.message:'');return;}
  $('addErr').textContent=err.message;
}
var searchTimer=null,hasYoutube=false;
function added(d){$('title').value='';$('artist').value='';results([]);videos(null);showYoutube();render(d);}
function showYoutube(){$('yt').hidden=$('official').hidden=!hasYoutube||$('title').value.trim().length<2;}
function length(ms){var s=Math.round(ms/1000);return Math.floor(s/60)+':'+('0'+s%60).slice(-2);}
function videos(list){
  var ol=$('videos');ol.textContent='';if(!list)return;
  if(!list.length){var no=document.createElement('li');no.className='sub';no.textContent='No video found. Try the singer too.';ol.appendChild(no);}
  list.forEach(function(v){
    var li=document.createElement('li');
    var g=document.createElement('span');g.className='grow';
    var t=document.createElement('span');t.className='t';t.style.whiteSpace='normal';t.textContent=v.title;
    var s=document.createElement('span');s.className='sub';s.textContent='YouTube · '+v.channel+' · '+length(v.durationMs);
    g.appendChild(t);g.appendChild(s);li.appendChild(g);
    var b=document.createElement('button');b.className='small';b.type='button';b.textContent='Add';b.setAttribute('aria-label','Add '+v.title);
    b.addEventListener('click',function(){$('addErr').textContent='';
      api('POST','/sing/queue',{code:code,title:v.title,source:'youtube',ref:v.id}).then(added).catch(fail)});
    li.appendChild(b);ol.appendChild(li);
  });
}
function findVideos(kind){
  var q=($('title').value.trim()+' '+$('artist').value.trim()).trim();if(q.length<2)return;
  $('addErr').textContent='';$('yt').disabled=$('official').disabled=true;
  api('GET','/sing/youtube?code='+code+'&kind='+kind+'&q='+encodeURIComponent(q)).then(function(j){videos(j.videos)}).catch(fail).then(function(){$('yt').disabled=$('official').disabled=false});
}
$('yt').addEventListener('click',function(){findVideos('karaoke')});
$('official').addEventListener('click',function(){findVideos('official')});
function results(list){
  var ol=$('results');ol.textContent='';
  list.forEach(function(song){
    var li=document.createElement('li');
    var g=document.createElement('span');g.className='grow';
    var t=document.createElement('span');t.className='t';t.textContent=song.title;
    var s=document.createElement('span');s.className='sub';s.textContent=(song.artist?song.artist+' · ':'')+(song.notes?'Sing mode':song.lyrics?'Lyrics':'Your songs');
    g.appendChild(t);g.appendChild(s);li.appendChild(g);
    var b=document.createElement('button');b.className='small';b.type='button';b.textContent='Add';
    b.addEventListener('click',function(){$('addErr').textContent='';
      api('POST','/sing/queue',{code:code,title:song.title,artist:song.artist,source:'library',ref:song.id}).then(added).catch(fail)});
    li.appendChild(b);ol.appendChild(li);
  });
}
$('title').addEventListener('input',function(){clearTimeout(searchTimer);videos(null);showYoutube();var q=$('title').value.trim();
  if(q.length<2){results([]);return;}
  searchTimer=setTimeout(function(){api('GET','/sing/songs?code='+code+'&q='+encodeURIComponent(q)).then(function(j){hasYoutube=!!j.youtube;showYoutube();if($('title').value.trim()===q)results(j.songs.slice(0,8))}).catch(function(){})},250);
});
function poll(){api('GET','/sing/room?code='+code).then(render).catch(fail);}
function startRoom(){show('room');poll();clearInterval(timer);timer=setInterval(poll,4000);}
// A phone in a pocket has no need to ask, and asks at once when it's looked at again.
document.addEventListener('visibilitychange',function(){
  if(!token||$('room').hidden)return;
  clearInterval(timer);if(!document.hidden)startRoom();
});
function startJoin(msg){clearInterval(timer);show('join');$('code').value=code;$('joinErr').textContent=msg||'';(code?$('name'):$('code')).focus();}
$('joinForm').addEventListener('submit',function(ev){ev.preventDefault();
  var c=$('code').value.replace(/\\D/g,'');
  api('POST','/sing/join',{code:c,name:$('name').value}).then(function(j){
    code=j.code;token=j.token;localStorage.setItem(key(code),token);history.replaceState(null,'','/sing?room='+code);startRoom();
  }).catch(function(e){$('joinErr').textContent=e.message});
});
$('addForm').addEventListener('submit',function(ev){ev.preventDefault();$('addErr').textContent='';
  api('POST','/sing/queue',{code:code,title:$('title').value,artist:$('artist').value}).then(added).catch(fail);
});
if(code&&token)startRoom();else startJoin('');
})();
</script>
</body>
</html>`;
}
