(function(){var k='mcb-theme',t=null;try{t=localStorage.getItem(k)}catch(e){}
if(t)document.documentElement.dataset.theme=t;
document.addEventListener('DOMContentLoaded',function(){var b=document.getElementById('theme');if(!b)return;
b.onclick=function(){var cur=document.documentElement.dataset.theme||(matchMedia('(prefers-color-scheme: dark)').matches?'dark':'light');
var n=cur==='dark'?'light':'dark';document.documentElement.dataset.theme=n;try{localStorage.setItem(k,n)}catch(e){}
document.dispatchEvent(new Event('themechange'))}})})();
