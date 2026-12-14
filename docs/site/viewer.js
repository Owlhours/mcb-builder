// Self-contained WebGL viewer: plain coloured boxes per block, no textures. Models load from models/<name>.js
(function(){
var M=window.MODELS||[],pick=document.getElementById('pick'),info=document.getElementById('info'),cv=document.getElementById('gl');
var gl=cv.getContext('webgl',{antialias:true});var cache={},cur=null,bufs=null;
var cam={yaw:0.7,pitch:0.5,dist:50,tx:0,ty:0,tz:0},spin=document.getElementById('spin');
function esc(s){return String(s).replace(/[&<>"]/g,function(c){return{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]})}
M.forEach(function(m){var o=document.createElement('option');o.value=m.name;o.textContent=m.name+' ('+m.blocks.toLocaleString('en')+')';pick.appendChild(o)});
if(!gl){info.textContent='This browser has no WebGL, so the 3D view is not available.';return}
var VS='attribute vec3 p;attribute vec4 c;uniform mat4 m;varying vec4 v;void main(){gl_Position=m*vec4(p,1.0);v=c;}';
var FS='precision mediump float;varying vec4 v;void main(){gl_FragColor=v;}';
function sh(t,s){var o=gl.createShader(t);gl.shaderSource(o,s);gl.compileShader(o);return o}
var pr=gl.createProgram();gl.attachShader(pr,sh(gl.VERTEX_SHADER,VS));gl.attachShader(pr,sh(gl.FRAGMENT_SHADER,FS));gl.linkProgram(pr);gl.useProgram(pr);
var aP=gl.getAttribLocation(pr,'p'),aC=gl.getAttribLocation(pr,'c'),uM=gl.getUniformLocation(pr,'m');
var BOX={full:[0,0,0,1,1,1],pane:[0,0,0,1,1,1],slab:[0,0,0,1,.5,1],slabtop:[0,.5,0,1,1,1],thin:[0,0,0,1,.0625,1],small:[.375,0,.375,.625,.6,.625]};
// faces: dir, 4 corners as (which of min/max per axis), shade
var FACES=[[[0,1,0],[[0,1,0],[0,1,1],[1,1,1],[1,1,0]],1.0],[[0,-1,0],[[0,0,0],[1,0,0],[1,0,1],[0,0,1]],.5],
[[1,0,0],[[1,0,0],[1,1,0],[1,1,1],[1,0,1]],.8],[[-1,0,0],[[0,0,0],[0,0,1],[0,1,1],[0,1,0]],.7],
[[0,0,1],[[0,0,1],[1,0,1],[1,1,1],[0,1,1]],.88],[[0,0,-1],[[0,0,0],[0,1,0],[1,1,0],[1,0,0]],.62]];
function hex(h){var n=parseInt(h.slice(1),16);return[n>>16&255,n>>8&255,n&255]}
function mesh(md){var W=md.w,H=md.h,L=md.l,raw=atob(md.data),N=raw.length,vol=new Uint8Array(N);for(var i=0;i<N;i++)vol[i]=raw.charCodeAt(i);
var pal=md.palette.map(function(p){return{col:hex(p[1]),a:p[2],shape:p[3],occ:p[3]==='full'&&p[2]>=1}});
var out=[{p:[],c:[]},{p:[],c:[]}],cx=W/2,cy=H/2,cz=L/2;
function at(x,y,z){if(x<0||y<0||z<0||x>=W||y>=H||z>=L)return 0;return vol[x+z*W+y*W*L]}
for(var y=0;y<H;y++)for(var z=0;z<L;z++)for(var x=0;x<W;x++){var v=vol[x+z*W+y*W*L];if(!v)continue;var P=pal[v-1],b=BOX[P.shape]||BOX.full,
full=P.shape==='full'||P.shape==='pane',o=out[P.a<1?1:0];
for(var f=0;f<6;f++){var F=FACES[f],d=F[0];if(full){var nv=at(x+d[0],y+d[1],z+d[2]);if(nv&&(pal[nv-1].occ||(nv===v)))continue}
for(var t=0;t<6;t++){var k=F[1][[0,1,2,0,2,3][t]];o.p.push(x+(k[0]?b[3]:b[0])-cx,y+(k[1]?b[4]:b[1])-cy,z+(k[2]?b[5]:b[2])-cz);
o.c.push(P.col[0]*F[2],P.col[1]*F[2],P.col[2]*F[2],P.a*255)}}}
return out.map(function(o){var pb=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,pb);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(o.p),gl.STATIC_DRAW);
var cb=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,cb);gl.bufferData(gl.ARRAY_BUFFER,new Uint8Array(o.c),gl.STATIC_DRAW);return{p:pb,c:cb,n:o.p.length/3}})}
function mul(a,b){var r=new Float32Array(16);for(var i=0;i<4;i++)for(var j=0;j<4;j++){var s=0;for(var k=0;k<4;k++)s+=a[k*4+j]*b[i*4+k];r[i*4+j]=s}return r}
function persp(f,asp,n,fa){var t=1/Math.tan(f/2);return new Float32Array([t/asp,0,0,0,0,t,0,0,0,0,(fa+n)/(n-fa),-1,0,0,2*fa*n/(n-fa),0])}
function look(e,c){var z=[e[0]-c[0],e[1]-c[1],e[2]-c[2]],l=Math.hypot(z[0],z[1],z[2]);z=z.map(function(v){return v/l});
var x=[z[2],0,-z[0]];l=Math.hypot(x[0],x[2])||1;x=[x[0]/l,0,x[2]/l];var y=[z[1]*x[2]-z[2]*x[1],z[2]*x[0]-z[0]*x[2],z[0]*x[1]-z[1]*x[0]];
return new Float32Array([x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-(x[0]*e[0]+x[1]*e[1]+x[2]*e[2]),-(y[0]*e[0]+y[1]*e[1]+y[2]*e[2]),-(z[0]*e[0]+z[1]*e[1]+z[2]*e[2]),1])}
function bg(){var s=getComputedStyle(document.documentElement).getPropertyValue('--surface').trim()||'#ffffff';var c=hex(s.length===4?'#'+s[1]+s[1]+s[2]+s[2]+s[3]+s[3]:s);return c.map(function(v){return v/255})}
var BG=bg();document.addEventListener('themechange',function(){setTimeout(function(){BG=bg()},0)});
matchMedia('(prefers-color-scheme: dark)').addEventListener('change',function(){BG=bg()});
function draw(){var r=cv.getBoundingClientRect(),dpr=Math.min(2,devicePixelRatio||1),w=Math.round(r.width*dpr),h=Math.round(r.height*dpr);
if(cv.width!==w||cv.height!==h){cv.width=w;cv.height=h}gl.viewport(0,0,w,h);gl.clearColor(BG[0],BG[1],BG[2],1);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
if(!bufs)return;var cp=Math.cos(cam.pitch),e=[cam.dist*cp*Math.sin(cam.yaw),cam.dist*Math.sin(cam.pitch),cam.dist*cp*Math.cos(cam.yaw)];
gl.uniformMatrix4fv(uM,false,mul(persp(0.8,w/h,cam.dist/100,cam.dist*4),look(e,[0,0,0])));gl.enable(gl.DEPTH_TEST);
bufs.forEach(function(b,i){if(!b.n)return;if(i){gl.enable(gl.BLEND);gl.blendFunc(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA);gl.depthMask(false)}
gl.bindBuffer(gl.ARRAY_BUFFER,b.p);gl.enableVertexAttribArray(aP);gl.vertexAttribPointer(aP,3,gl.FLOAT,false,0,0);
gl.bindBuffer(gl.ARRAY_BUFFER,b.c);gl.enableVertexAttribArray(aC);gl.vertexAttribPointer(aC,4,gl.UNSIGNED_BYTE,true,0,0);
gl.drawArrays(gl.TRIANGLES,0,b.n);gl.depthMask(true);gl.disable(gl.BLEND)})}
var last=0;function loop(t){if(spin.checked&&!drag)cam.yaw+=(t-last)/1000*0.25;last=t;draw();requestAnimationFrame(loop)}requestAnimationFrame(loop);
function reset(md){cam.yaw=0.7;cam.pitch=0.45;cam.dist=Math.max(8,1.7*Math.hypot(md.w,md.h,md.l))}
function show(md){cur=md;if(bufs)bufs.forEach(function(b){gl.deleteBuffer(b.p);gl.deleteBuffer(b.c)});bufs=mesh(md);reset(md);
var r=md.result,t='<b>'+esc(md.name)+'</b><br>'+md.blocks.toLocaleString('en')+' blocks, '+md.w+'×'+md.h+'×'+md.l+', '+md.palette.length+' block kinds<br>';
t+=r?('One run (builder mod 1.0.0, '+esc(r.day)+'): '+(r.passed?'passed':'failed')+', '+(r.ticks||0).toLocaleString('en')+' game ticks ('+r.tpb+' per block), missing '+r.missing+', wrong '+r.wrong+', left behind '+r.left):'No recorded run.';
t+='<br><span>Origin: '+esc(md.why)+'</span>';info.innerHTML=t}
window.MCB_MODEL=function(md){cache[md.name]=md;if(pick.value===md.name)show(md)};
function load(n){if(cache[n])return show(cache[n]);info.textContent='Loading '+n+'…';var s=document.createElement('script');s.src='models/'+encodeURIComponent(n)+'.js';
s.onerror=function(){info.textContent='Could not load '+n};document.body.appendChild(s)}
pick.onchange=function(){if(pick.value){history.replaceState(null,'','#'+pick.value);load(pick.value)}};
var h=decodeURIComponent(location.hash.slice(1));pick.value=M.some(function(m){return m.name===h})?h:(M[0]&&M[0].name);pick.onchange();
var drag=null,pts={};
cv.addEventListener('pointerdown',function(e){cv.setPointerCapture(e.pointerId);pts[e.pointerId]=[e.clientX,e.clientY];drag=true});
cv.addEventListener('pointermove',function(e){if(!pts[e.pointerId])return;var ids=Object.keys(pts),p=pts[e.pointerId];
if(ids.length===1){cam.yaw-=(e.clientX-p[0])*0.008;cam.pitch=Math.max(-1.5,Math.min(1.5,cam.pitch+(e.clientY-p[1])*0.008))}
else if(ids.length===2){var o=pts[ids[0]==e.pointerId?ids[1]:ids[0]],d0=Math.hypot(p[0]-o[0],p[1]-o[1]),d1=Math.hypot(e.clientX-o[0],e.clientY-o[1]);if(d1>0)cam.dist*=d0/d1}
pts[e.pointerId]=[e.clientX,e.clientY]});
function up(e){delete pts[e.pointerId];if(!Object.keys(pts).length)drag=null}cv.addEventListener('pointerup',up);cv.addEventListener('pointercancel',up);
cv.addEventListener('wheel',function(e){e.preventDefault();cam.dist*=Math.exp(e.deltaY*0.001)},{passive:false});
cv.addEventListener('dblclick',function(){if(cur)reset(cur)})})();
