(function(){var tip=document.getElementById('tip');if(!tip)return;
function show(e){var t=e.target.closest&&e.target.closest('[data-tip]');if(!t){tip.hidden=true;return}
tip.textContent=t.getAttribute('data-tip');tip.hidden=false;var x=e.clientX+14,y=e.clientY+14;
var w=tip.offsetWidth,h=tip.offsetHeight;if(x+w>innerWidth-8)x=e.clientX-w-14;if(y+h>innerHeight-8)y=e.clientY-h-14;
tip.style.left=x+'px';tip.style.top=y+'px'}
document.addEventListener('mousemove',show);document.addEventListener('mouseleave',function(){tip.hidden=true});
document.addEventListener('touchstart',function(e){var p=e.touches[0];show({target:e.target,clientX:p.clientX,clientY:p.clientY})},{passive:true})})();
