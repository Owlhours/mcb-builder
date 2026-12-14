(function(){var D=window.LIB||[],tb=document.getElementById('rows'),cnt=document.getElementById('count'),more=document.getElementById('more');
var key=3,asc=false,shown=200,F={};function share(r){return r[3]?r[4]/r[3]:0}
function val(r,k){return k===9?share(r):r[k]}
function get(){var q=(F.q||'').toLowerCase();return D.filter(function(r){return(!F.band||r[1]===F.band)&&(F.verd===''||F.verd==null||String(r[5])===F.verd)
&&(!F.env||r[6]===F.env)&&(F.orig===''||F.orig==null||String(r[8])===F.orig)&&(!q||r[0].toLowerCase().indexOf(q)>=0)})}
function esc(s){return String(s).replace(/[&<>"]/g,function(c){return{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]})}
function draw(){var L=get();L.sort(function(a,b){var x=val(a,key),y=val(b,key);return(x<y?-1:x>y?1:0)*(asc?1:-1)});
var h=[];L.slice(0,shown).forEach(function(r){var id=r[8]?'<a href="viewer.html#'+encodeURIComponent(r[0])+'">'+esc(r[0])+'</a>':esc(r[0]);
h.push('<tr><td class="id">'+id+'</td><td>'+r[1]+'</td><td>'+(r[2]<0?'?':r[2].toLocaleString('en'))+'</td><td>'+r[3].toLocaleString('en')+
'</td><td>'+r[4].toLocaleString('en')+'</td><td>'+Math.round(100*share(r))+' %</td><td class="'+(r[5]?'pass">✓ passed':'fail">✗ failed')+
'</td><td>'+r[6]+'</td><td>'+r[7]+'</td></tr>')});tb.innerHTML=h.join('');
cnt.textContent=L.length.toLocaleString('en')+' builds match'+(L.length>shown?', showing the first '+shown:'');more.hidden=L.length<=shown;
document.querySelectorAll('.lib th').forEach(function(th){if(+th.dataset.k===key)th.setAttribute('aria-sort',asc?'ascending':'descending');else th.removeAttribute('aria-sort')})}
[['fband','band'],['fverd','verd'],['fenv','env'],['forig','orig'],['fq','q']].forEach(function(p){var el=document.getElementById(p[0]);
el.addEventListener('input',function(){F[p[1]]=el.value;shown=200;draw()})});
document.querySelectorAll('.lib th').forEach(function(th){th.tabIndex=0;var go=function(){var k=+th.dataset.k;if(k===key)asc=!asc;else{key=k;asc=k<2}draw()};
th.onclick=go;th.onkeydown=function(e){if(e.key==='Enter')go()}});
more.onclick=function(){shown+=500;draw()};draw()})();
