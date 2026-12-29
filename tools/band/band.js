import * as T from 'three';
const q=new URLSearchParams(location.search), N=+(q.get('n')||8), W=+(q.get('w')||420), C=+(q.get('c')||4), from=+(q.get('a')||0), list=q.get('list')?q.get('list').split(',').map(Number):null;
const K={black:{m:0x5a5b5e,p:0x5c5d60,rm:.36},orange:{q:.6,b:[255,62,10],s:[255,150,40],m:0xc9cacc,p:0xb9babd,rm:.33},navy:{q:.72,b:[22,36,62],s:[120,150,184],m:0x3c4862,p:0x424d64,rm:.42},beige:{q:.6,b:[196,170,146],s:[238,222,204],m:0xdcc08c,p:0xd2b684,rm:.36}}[q.get('k')||'black'];
const r=new T.WebGLRenderer({antialias:true,alpha:true,preserveDrawingBuffer:true}); r.setPixelRatio(1); r.setSize(W*2,W*2); r.toneMapping=T.ACESFilmicToneMapping; r.toneMappingExposure=1.25; r.setClearColor(0,0);
// studio of soft light panels
const env=new T.Scene(); env.background=new T.Color(0x15171b);
const panel=(x,y,z,w,h,k,c=0xffffff)=>{const m=new T.Mesh(new T.PlaneGeometry(w,h),new T.MeshBasicMaterial({color:new T.Color(c).multiplyScalar(k),side:2}));m.position.set(x,y,z);m.lookAt(0,0,0);env.add(m)};
panel(-9,5,8,5,12,7);panel(10,3,3,3,14,9);panel(0,12,2,14,5,6);panel(-10,1,-7,4,12,5,0xdfe8ff);panel(8,-2,-9,6,8,3,0xffe6cc);panel(2,-10,5,12,3,1.4);
const envT=new T.PMREMGenerator(r).fromScene(env,.03).texture;
const sc=new T.Scene(); sc.environment=envT; const key=new T.DirectionalLight(0xffffff,1.7); key.position.set(-30,50,70); sc.add(key); const rim=new T.DirectionalLight(0xeaf0ff,1.5); rim.position.set(50,20,-60); sc.add(rim);
// twill: diagonal cords with lighter broken stitches; tile = 8 x 8 mm
function twill(){const s=1024,mk=()=>{const c=document.createElement('canvas');c.width=c.height=s;return c},a=mk(),b=mk(),x=a.getContext('2d'),y=b.getContext('2d');let seed=7;const rnd=()=>(seed=(seed*16807)%2147483647)/2147483647;
 const im=x.createImageData(s,s),bm=y.createImageData(s,s),ribs=8,threads=32;
 const M=1/s,fr=v=>v-Math.floor(v);
 for(let j=0;j<s;j++)for(let i=0;i<s;i++){const u=i*M,v=j*M,wob=.05*Math.sin((u*3+v*2)*2*Math.PI),d=fr(u*7+v*8+wob),al=u*20-v*20,rib=Math.sin(d*Math.PI);
  const knit=Math.sin(fr(u*40)*Math.PI)*Math.sin(fr(v*40+Math.floor(u*40)*.5)*Math.PI);
  const e=(d-.5)/.2,skew=fr(al*.5+e*.28),st=Math.abs(e)<1?(1-e*e)*Math.max(0,Math.sin(skew*Math.PI)*1.25-.22):0; const n=(rnd()-.5);
  const g=Math.max(0,3+rib*5+knit*13+st*84*(1+n*.5)+n*7),h=50+rib*70+knit*60+st*70+n*16;const k=(j*s+i)*4;
  if(K.b){const f=Math.max(.12,.52+rib*.2+knit*.3+n*.1),z=Math.min(1,st*K.q*(1+n*.4));for(let c=0;c<3;c++)im.data[k+c]=K.b[c]*f*(1-z)+K.s[c]*z;im.data[k+3]=255}else{im.data[k]=g;im.data[k+1]=g*1.01;im.data[k+2]=g*1.03;im.data[k+3]=255}bm.data[k]=bm.data[k+1]=bm.data[k+2]=h;bm.data[k+3]=255}
 x.putImageData(im,0,0);y.putImageData(bm,0,0);const t=[a,b].map(c=>{const t=new T.CanvasTexture(c);t.wrapS=t.wrapT=T.RepeatWrapping;t.anisotropy=16;return t});t[0].colorSpace=T.SRGBColorSpace;return t}
const [col,bump]=twill(); const cloth=new T.MeshPhysicalMaterial({map:col,bumpMap:bump,bumpScale:3.4,roughness:1,metalness:0,specularIntensity:.22,envMapIntensity:.8});
const metal=new T.MeshPhysicalMaterial({color:K.m,metalness:1,roughness:K.rm,envMapIntensity:1.15}), plate=new T.MeshPhysicalMaterial({color:K.p,metalness:1,roughness:K.rm+.06,envMapIntensity:1.1}), gloss=new T.MeshPhysicalMaterial({color:0x050608,roughness:.12,clearcoat:1,clearcoatRoughness:.05,envMapIntensity:.9});
const g=new T.Group(); sc.add(g);
// a strap of rounded cross-section along a path in the y-z plane
function strap(pts,w,t,closed=false,n=260){const cv=new T.CatmullRomCurve3(pts.map(p=>new T.Vector3(0,p[0],p[1])),closed,'centripetal'),L=cv.getLength(),cs=[],h=t/2,hw=w/2,R=h*.98,S=6;
 for(const [cx,a0] of [[hw-R,-90],[-hw+R,90]])for(let i=0;i<=S;i++){const a=(a0+180*i/S)*Math.PI/180;cs.push([cx+R*Math.cos(a),R*Math.sin(a)])} // flat sides get extra points
 const prof=[];for(let i=0;i<cs.length;i++){const a=cs[i],b=cs[(i+1)%cs.length];prof.push(a);if(Math.abs(a[0]-b[0])>5)for(let k=1;k<16;k++)prof.push([a[0]+(b[0]-a[0])*k/16,a[1]])}prof.push(prof[0]);
 const P=[],U=[],I=[];let m=prof.length,ac=[0];for(let k=1;k<m;k++)ac.push(ac[k-1]+Math.hypot(prof[k][0]-prof[k-1][0],prof[k][1]-prof[k-1][1]));
 for(let i=0;i<=n;i++){const p=cv.getPointAt(i/n),d=cv.getTangentAt(i/n),nn=new T.Vector3(0,-d.z,d.y);for(let k=0;k<m;k++){P.push(prof[k][0],p.y+nn.y*prof[k][1],p.z+nn.z*prof[k][1]);U.push((prof[k][1]>=0?1:-1)*prof[k][0]/17+(Math.abs(prof[k][0])>hw-R?.02*k:0),i/n*L/17)}}
 for(let i=0;i<n;i++)for(let k=0;k<m-1;k++){const a=i*m+k,b=a+1,c=a+m,d=c+1;I.push(a,b,c,b,d,c)}
 const G=new T.BufferGeometry();G.setAttribute('position',new T.Float32BufferAttribute(P,3));G.setAttribute('uv',new T.Float32BufferAttribute(U,2));G.setIndex(I);G.computeVertexNormals();const M=cloth.clone();M.side=2;const o=new T.Mesh(G,M);g.add(o);return o}
const SW=25;
// over the pod, seen through the frame
strap([[20,-3],[18,-.4],[15.6,1.0],[9,1.55],[0,1.75],[-9,1.55],[-15.6,1.0],[-18,-.4],[-20,-3]],25.6,1.7);
// round the wrist
strap([[20.4,-3.4],[24.6,-7],[28.3,-14],[28.6,-23],[25.5,-34],[17,-43.5],[5,-48.3],[-8,-47.2],[-19,-40.5],[-26,-30],[-28.4,-19],[-27.4,-10.5],[-24.4,-6.6],[-20.4,-3.4]],SW,1.7);
// the end that folds back over and holds
strap([[-26.6,-32.6],[-21.6,-41.2],[-10,-48.8],[4.5,-50.6],[17.5,-45.8],[26.8,-35.6],[30.3,-24],[30.2,-15.6]],SW-.6,1.6);
// frame: bars
const Rb=3.9,zb=-1.0,yb=20.4,X=14.3;
const bar=(y)=>{const pr=[],B=.35,X=14.1,Rb=3.88;pr.push(new T.Vector2(0,-X));for(let k=0;k<=6;k++){const a=k/6*Math.PI/2;pr.push(new T.Vector2(Rb-B+B*Math.sin(a),-X+B-B*Math.cos(a)))}for(let k=0;k<=6;k++){const a=k/6*Math.PI/2;pr.push(new T.Vector2(Rb-B+B*Math.cos(a),X-B+B*Math.sin(a)))}pr.push(new T.Vector2(0,X));const m=new T.Mesh(new T.LatheGeometry(pr,96),metal);m.rotation.z=Math.PI/2;m.position.set(0,y,zb);g.add(m)};bar(yb);bar(-yb);
const sh=new T.Shape(),zf=zb+Rb,zr=zb-Rb;sh.moveTo(yb,zf);sh.lineTo(-yb,zf);sh.absarc(-yb,zb,Rb,Math.PI/2,Math.PI*1.5,false);sh.bezierCurveTo(-15,zr+.1,-13,zr+1.9,-6,zr+2.1);sh.lineTo(6,zr+2.1);sh.bezierCurveTo(13,zr+1.9,15,zr+.1,yb,zr);sh.absarc(yb,zb,Rb,-Math.PI/2,Math.PI/2,false);
for(const s of [-1,1]){const e=new T.ExtrudeGeometry(sh,{depth:.55,bevelEnabled:true,bevelThickness:.3,bevelSize:.3,bevelOffset:-.3,bevelSegments:5,curveSegments:40});e.applyMatrix4(new T.Matrix4().makeBasis(new T.Vector3(0,1,0),new T.Vector3(0,0,1),new T.Vector3(1,0,0)));const m=new T.Mesh(e,plate);m.position.x=s>0?X-.80:-X+.25;g.add(m)}
// pod: rounded, a little domed towards the wrist
function box(w,h,d,R,m,z,dome=0){const s=new T.Shape(),a=w/2,b=h/2;s.moveTo(-a+R,-b);s.lineTo(a-R,-b);s.quadraticCurveTo(a,-b,a,-b+R);s.lineTo(a,b-R);s.quadraticCurveTo(a,b,a-R,b);s.lineTo(-a+R,b);s.quadraticCurveTo(-a,b,-a,b-R);s.lineTo(-a,-b+R);s.quadraticCurveTo(-a,-b,-a+R,-b);const e=new T.ExtrudeGeometry(s,{depth:d-1.6,bevelEnabled:true,bevelThickness:.8,bevelSize:.8,bevelOffset:-.8,bevelSegments:8,curveSegments:16});e.translate(0,0,-(d-1.6)/2);const o=new T.Mesh(e,m);o.position.z=z;g.add(o);return o}
box(25.4,36,7.4,4,gloss,-3.6); const dome=new T.Mesh(new T.SphereGeometry(1,48,32),gloss);dome.scale.set(12.2,17.2,1.5);dome.position.z=-7.0;g.add(dome);
const flat=(w,h,x,y,rot,m,z=-8.55)=>{const o=new T.Mesh(new T.BoxGeometry(w,h,.15),m);o.position.set(x,y,z+ (x*x+y*y)*.0062);o.rotation.z=rot;g.add(o)};
const led=new T.MeshStandardMaterial({color:0xb9b49e,roughness:.35,metalness:.3}),eye=new T.MeshPhysicalMaterial({color:0x22262e,roughness:.18,clearcoat:1}),gold=new T.MeshStandardMaterial({color:0xd9dadc,roughness:.22,metalness:1});
const ring=new T.Mesh(new T.RingGeometry(6.75,6.95,80),new T.MeshStandardMaterial({color:0x2a2e35,roughness:.4,side:2}));ring.position.z=-8.3;g.add(ring);flat(1.3,1.3,0,0,0,led);for(let k=0;k<8;k++){const a=k*Math.PI/4+Math.PI/8,R=4.6;k%2?flat(1.4,1.4,R*Math.cos(a),R*Math.sin(a),a,led):flat(2.5,1.2,R*Math.cos(a),R*Math.sin(a),a,eye)}
for(const x of [-1.7,1.7]){const o=new T.Mesh(new T.CylinderGeometry(.85,.85,.3,32),gold);o.rotation.x=Math.PI/2;o.scale.set(1,1,1.45);o.position.set(x,12.4,-8.0);o.scale.z=1;g.add(o)}
// status light on the long side, where pod meets frame
const lampM=new T.MeshBasicMaterial({color:0x18d957,toneMapped:false});const lamp=new T.Mesh(new T.CapsuleGeometry(.5,1.9,8,16),lampM);lamp.position.set(12.55,0,-4.5);g.add(lamp);
// clasp: slim loop at the back of the wrist
const cl=new T.Group(),rod=(w,h,d,x,y)=>{const m=new T.Mesh(new T.BoxGeometry(w,h,d,1,1,1),metal);m.position.set(x,y,0);cl.add(m)};rod(28.4,1.0,2.4,0,1.5);rod(28.4,1.0,2.4,0,-3.4);rod(1.0,5.9,2.4,13.7,-.95);rod(1.0,5.9,2.4,-13.7,-.95);cl.position.set(0,-26.3,-30.4);cl.scale.set(.97,.62,.8);cl.rotation.x=1.02;g.add(cl);
g.children.forEach(o=>o.position.z+=0); const mid=new T.Vector3(0,0,-22); const turn=new T.Group(); sc.remove(g); g.position.sub(mid); turn.add(g); sc.add(turn);
const cam=new T.PerspectiveCamera(20,1,10,900); const pitch=(+(q.get('p')||-11))*Math.PI/180, D=+(q.get('d')||218); cam.position.set(0,Math.sin(pitch)*D,Math.cos(pitch)*D); cam.lookAt(0,-1,0); const roll=+(q.get('r')||-13);turn.rotation.order='YXZ';const outer=new T.Group();sc.add(outer);outer.add(turn);outer.rotation.z=roll*Math.PI/180;
const rows=Math.ceil((list?list.length:N)/C),out=document.createElement('canvas');out.width=C*W;out.height=rows*W;const o=out.getContext('2d');o.imageSmoothingQuality='high';document.body.append(out);const pos=[];const ray=new T.Raycaster();
(list||[...Array(N).keys()].map(k=>from+k*360/N)).forEach((deg,k)=>{turn.rotation.y=deg*Math.PI/180;sc.updateMatrixWorld(true);r.render(sc,cam);o.drawImage(r.domElement,(k%C)*W,Math.floor(k/C)*W,W,W);const p=new T.Vector3();lamp.getWorldPosition(p);const s=p.clone().project(cam);ray.setFromCamera(new T.Vector2(s.x,s.y),cam);const hit=ray.intersectObjects([turn],true)[0];pos.push([+((s.x+1)/2).toFixed(4),+((1-s.y)/2).toFixed(4),hit&&hit.object===lamp?1:0])});
const j=document.createElement('script');j.type='application/json';j.id='pos';j.textContent=JSON.stringify(pos);document.body.append(j);document.title='done';
