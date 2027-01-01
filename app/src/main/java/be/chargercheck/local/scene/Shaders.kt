package be.chargercheck.local.scene

/** GLSL ES 3.00. Alles wordt berekend: er zijn geen texturen of modelbestanden. */
internal object Shaders {
    private const val HEAD = "#version 300 es\nprecision highp float;\nprecision highp int;\n"

    private const val NOISE = """
float hash(vec2 p){ p=fract(p*vec2(123.34,345.45)); p+=dot(p,p+34.345); return fract(p.x*p.y); }
float noise(vec2 p){ vec2 i=floor(p),f=fract(p); f=f*f*(3.-2.*f);
  return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),f.x),f.y); }
float fbm(vec2 p){ return .55*noise(p)+.3*noise(p*2.1+7.)+.15*noise(p*4.3+3.); }
"""

    /** Studio om in te weerspiegelen: lichtbakken links, rechts en boven, met een warme rand achteraan. */
    private const val ENV = """
float strip(float x,float c,float w,float s){ return smoothstep(w+s,w-s*.5,abs(x-c)); }
vec3 env(vec3 d,float rough){
  float s=.05+rough*.9; float az=atan(d.x,d.z);
  vec3 c=mix(vec3(.010,.016,.020),vec3(.045,.070,.085),smoothstep(-.5,.8,d.y));
  float el=smoothstep(-.75,-.45+s,d.y)*smoothstep(.95,.6-s*.4,d.y);
  float k=1./(1.+rough*3.);
  c+=vec3(.62,.90,1.)*2.3*k*strip(az,-1.05,.20,s)*el;
  c+=vec3(.55,.80,.95)*1.1*k*strip(az,1.25,.12,s)*el;
  c+=vec3(1.,.55,.25)*1.5*k*strip(abs(az),2.55,.18,s)*el;
  c+=vec3(.75,.92,1.)*1.4*k*smoothstep(.80-s*.4,.92+s*.3,d.y);
  return c;
}
vec3 shade(vec3 n,vec3 v,vec3 albedo,float metal,float rough,vec3 glow,vec3 toGlow){
  float nv=clamp(dot(n,v),0.,1.);
  vec3 f0=mix(vec3(.045),albedo,metal);
  vec3 F=f0+(max(vec3(1.-rough),f0)-f0)*pow(1.-nv,5.);
  vec3 c=env(reflect(-v,n),rough)*F;
  vec3 amb=mix(vec3(.02,.03,.035),vec3(.16,.21,.24),n.y*.5+.5);
  c+=albedo*(1.-metal)*amb;
  float d2=dot(toGlow,toGlow); vec3 l=toGlow/sqrt(d2+.001);
  c+=glow*(albedo*.5+.04)*max(dot(n,l)*.7+.3,0.)/(.6+d2);
  return c;
}
"""

    const val FULL_VS = HEAD + """
out vec2 vUv;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2); vUv=p; gl_Position=vec4(p*2.-1.,1.,1.); }"""

    // Zelfde kijkstralen als de modellen, zodat vloer en objecten samen bewegen.
    private const val RAY = """
in vec2 vUv; out vec4 o;
uniform vec4 uProj; uniform vec2 uPitch; uniform vec3 uEye; uniform float uTime; uniform vec2 uTilt;
uniform vec3 uGlow; uniform float uPower; uniform float uFlash; uniform float uFloor;
vec3 ray(){ vec2 n=(vUv*2.-1.-uProj.zw)/uProj.xy; vec3 d=normalize(vec3(n,-1.));
  return vec3(d.x,d.y*uPitch.x+d.z*uPitch.y,-d.y*uPitch.y+d.z*uPitch.x); }
"""

    /** Donkere hal met mist en lichtstralen. */
    const val SKY_FS = HEAD + NOISE + RAY + """
void main(){
  vec3 d=ray(); vec2 q=d.xy/max(-d.z,.25); q+=uTilt*.10; q.x+=uEye.x*.045;
  vec3 c=mix(vec3(.010,.020,.026),vec3(.004,.007,.010),smoothstep(-.1,1.1,q.y));
  float fog=fbm(q*vec2(1.6,2.6)+vec2(uTime*.022,-uTime*.010));
  float low=exp(-abs(q.y+.16)*3.2);
  c+=vec3(.030,.072,.082)*fog*low*.85+uGlow*.045*fog*low*uPower;
  for(int i=0;i<3;i++){
    float f=float(i); vec2 src=vec2(-1.3+f*1.35+uTilt.x*.25,1.75);
    vec2 r=q-src; float a=atan(r.x+.10*(f-1.),-r.y); float w=.085+.03*f;
    float beam=exp(-a*a/(w*w))*exp(-length(r)*.62);
    beam*=.55+.45*noise(vec2(a*26.+f*9.,uTime*.13+f)); beam*=.5+.8*fbm(q*3.+uTime*.03+f*5.);
    c+=mix(vec3(.24,.50,.58),vec3(.42,.36,.28),f*.33)*beam*.26;
  }
  for(int i=-2;i<3;i++){
    float x=float(i)*1.02-fract(uEye.x*.10)*1.02+.5-uTilt.x*.05; float e=abs(q.x-x);
    c*=1.-.45*smoothstep(.10,.07,e)*smoothstep(-.35,-.1,q.y);
    c+=vec3(.05,.15,.15)*smoothstep(.012,.0,abs(e-.085))*exp(-abs(q.y-.25)*1.6);
  }
  c+=uGlow*uFlash*.10*exp(-dot(q,q)*1.3);
  o=vec4(c,1.);
}"""

    /** Natte vloer met tegels; de alfa laat de weerspiegeling van de modellen door. */
    const val FLOOR_FS = HEAD + NOISE + RAY + """
void main(){
  vec3 d=ray(); if(d.y>-.002) discard;
  float t=(uFloor-uEye.y)/d.y; vec3 p=uEye+d*t; float dist=length(p.xz-uEye.xz);
  vec2 g=p.xz*.9; vec2 f=abs(fract(g)-.5); vec2 w=fwidth(g)+.0008;
  float seam=max(smoothstep(.5-.016-w.x,.5,f.x),smoothstep(.5-.016-w.y,.5,f.y));
  seam*=1.-smoothstep(.25,.8,max(w.x,w.y));
  float wet=fbm(p.xz*1.1+3.); float tile=hash(floor(g+.5));
  vec3 c=vec3(.010,.015,.018)*(.6+.7*tile)+vec3(.008)*noise(p.xz*9.);
  vec2 h=p.xz-vec2(uEye.x,0.); float r=length(h);
  c+=uGlow*uPower*.22*exp(-r*r*.42)*(.6+.5*wet);
  c+=vec3(.05,.085,.10)*exp(-dot(h-vec2(-1.5,-1.),h-vec2(-1.5,-1.))*.25)*.55;
  vec3 line=mix(vec3(.03,.10,.10),uGlow,.55)*(.10+uPower*.9*exp(-r*.75));
  c=mix(c,c*.3,seam)+line*seam*.8;
  c+=uGlow*uFlash*1.6*exp(-pow((r-(1.-uFlash)*5.)*3.2,2.));
  float fres=pow(1.-clamp(-d.y,0.,1.),3.);
  float a=clamp(.90-.46*smoothstep(.25,.75,wet)-.30*fres,.25,.95);
  float far=exp(-max(dist-6.,0.)*.16);
  o=vec4(c,a*far);
}"""

    const val SOLID_VS = HEAD + """
layout(location=0) in vec3 aPos; layout(location=1) in vec3 aNor; layout(location=2) in vec2 aUv;
uniform mat4 uVP,uModel; out vec3 vPos,vNor; out vec2 vUv; out vec3 vObj;
void main(){ vec4 p=uModel*vec4(aPos,1.); vPos=p.xyz; vNor=mat3(uModel)*aNor; vUv=aUv; vObj=aPos; gl_Position=uVP*p; }"""

    /** Metaal en kunststof. uKind kiest het patroon: 0 glad, 1 geborsteld, 2 cellen, 3 kabel, 4 lichtstrook, 5 telefoonscherm, 6 wijzerplaat. */
    const val SOLID_FS = HEAD + NOISE + ENV + """
in vec3 vPos,vNor; in vec2 vUv; in vec3 vObj; out vec4 o;
uniform vec3 uEye,uAlbedo,uEmis,uGlow,uGlowPos; uniform vec2 uMR; uniform int uKind; uniform vec4 uP; uniform float uDim;
uniform sampler2D uFace;
void main(){
  vec3 v=normalize(uEye-vPos); vec3 n=normalize(vNor); if(dot(n,v)<0.) n=-n;
  vec3 al=uAlbedo; float rough=uMR.y; vec3 em=uEmis;
  if(uKind==1){ float b=noise(vec2(vUv.x*3.,vObj.y*120.)); rough=clamp(rough+(b-.5)*.22,.04,1.); al*=.86+.25*b; }
  if(uKind==2){
    vec2 g=vec2(vUv.x*26.,vUv.y*9.); vec2 c=floor(g); vec2 f=abs(fract(g)-.5);
    float gap=smoothstep(.5,.40,max(f.x,f.y)); float worn=step(uP.x,fract(hash(c+.5)*.97+.003*c.x));
    float wrap=.5+.5*sin(vUv.y*6.283*14.);
    al=mix(al*.28,al,gap)*(.75+.25*wrap); al=mix(al,vec3(.045,.038,.034),worn*.86); rough=mix(rough,.85,worn);
    em=uEmis*gap*(1.-worn)*(.16+.55*hash(c+9.)*(.7+.3*sin(uP.y*1.3+hash(c)*20.)));
    em+=vec3(1.,.22,.04)*uP.z*gap*(1.-worn)*.5*noise(g*.35+uP.y*.1);
  }
  if(uKind==3){ float x=fract(vUv.y*5.-uP.y); em=uEmis*(.10+1.6*pow(x,7.)*smoothstep(1.,.93,x)); }
  if(uKind==4){ em=uEmis*smoothstep(.0,.25,vUv.x)*smoothstep(1.,.75,vUv.x); }
  if(uKind==5 && vNor.z!=0. && vObj.z>0.){
    vec2 q=vUv; float rim=smoothstep(.02,.05,min(min(q.x,1.-q.x),min(q.y,1.-q.y)*1.8)); al=vec3(.006); rough=.08;
    vec2 b=(q-vec2(.5,.5))/vec2(.26,.30); float box=max(abs(b.x),abs(b.y)); float fr=smoothstep(.07,.03,abs(box-1.));
    float fill=step(box,.86)*step(b.y*.5+.5,uP.x*.86+.07); float wv=.75+.25*sin(b.y*18.-uP.y*5.);
    em=rim*(uEmis*(.05+.9*fr+.75*fill*wv));
  }
  if(uKind==6){
    vec2 q=vObj.xz; float r=length(q); al=vec3(.012,.016,.018)*(1.+.6*noise(vec2(atan(q.x,q.y)*60.,r*3.))); rough=.35;
    float ink=texture(uFace,q*.5/uP.x+.5).r; em=vec3(.75,.95,.92)*ink*.95+uGlow*.05*smoothstep(1.,.2,r);
  }
  vec3 c=shade(n,v,al,uMR.x,rough,uGlow,uGlowPos-vPos)+em;
  o=vec4(c*uDim,1.);
}"""

    const val GLASS_FS = HEAD + NOISE + ENV + """
in vec3 vPos,vNor; in vec2 vUv; in vec3 vObj; out vec4 o;
uniform vec3 uEye,uGlow; uniform float uBack;
void main(){
  vec3 v=normalize(uEye-vPos); vec3 n=normalize(vNor); float s=dot(n,v); if(s<0.) n=-n; float nv=abs(s);
  float f=.04+.96*pow(1.-nv,4.); vec3 r=env(reflect(-v,n),.03);
  float mark=smoothstep(.006,.002,abs(fract(vUv.y*10.)-.5)*.1)*step(.5,fract(vUv.x*4.+.22))*step(fract(vUv.x*4.+.22),.62);
  vec3 c=r*(.16+f)*mix(1.,.35,uBack)+uGlow*.10*pow(1.-nv,2.)+vec3(.5,.9,.85)*mark*.16*(1.-uBack);
  o=vec4(c,clamp(f*.55+.03+mark*.1,0.,.8)*mix(1.,.5,uBack));
}"""

    /** Vloeistof: de bovenrand volgt de golven, het deksel is een aparte schijf (uCap=1). */
    const val LIQUID_VS = HEAD + """
layout(location=0) in vec3 aPos; layout(location=1) in vec3 aNor; layout(location=2) in vec2 aUv;
uniform mat4 uVP,uModel; uniform vec4 uLiquid; uniform vec2 uSlosh; uniform float uTime,uCap,uRough;
out vec3 vPos,vNor; out vec2 vUv; out float vTop;
float h(vec2 p){ return dot(p,uSlosh)+uRough*(sin(p.x*7.+uTime*2.3)*.5+sin(p.y*9.-uTime*1.9+1.)*.35+sin((p.x+p.y)*13.+uTime*3.7)*.15); }
void main(){
  vec3 p=aPos; vec2 x=p.xz*uLiquid.z; float top=clamp(uLiquid.y+h(x),uLiquid.x+.004,uLiquid.w);
  vec3 n=aNor; float y=top;
  if(uCap>.5){ float e=.02; n=normalize(vec3(h(x-vec2(e,0))-h(x+vec2(e,0)),2.*e,h(x-vec2(0,e))-h(x+vec2(0,e)))); }
  else y=mix(uLiquid.x,top,aUv.y);
  vTop=top-y; vec4 w=uModel*vec4(x.x,y,x.y,1.); vPos=w.xyz; vNor=mat3(uModel)*n; vUv=aUv; gl_Position=uVP*w;
}"""

    const val LIQUID_FS = HEAD + NOISE + ENV + """
in vec3 vPos,vNor; in vec2 vUv; in float vTop; out vec4 o;
uniform vec3 uEye,uGlow; uniform float uTime,uCap,uPower,uDim,uFlow;
void main(){
  vec3 v=normalize(uEye-vPos); vec3 n=normalize(vNor); float nv=abs(dot(n,v));
  float a=vUv.x*6.283; vec2 q=vec2(sin(a)*1.4+cos(a),vPos.y*1.7);
  float sw=fbm(q+vec2(0.,-uTime*.25*uFlow)+fbm(q*1.7+uTime*.12)*1.3);
  float veins=pow(1.-abs(sw*2.-1.),5.);
  vec3 deep=uGlow*.06; vec3 c=mix(deep,uGlow*.34,nv*(.25+.9*sw))+uGlow*veins*(.22+.45*uPower);
  c+=uGlow*.8*exp(-vTop*16.)*(1.-uCap);
  if(uCap>.5){ c=uGlow*(.34+.30*sw)+env(reflect(-v,n),.06)*.55; }
  c+=env(reflect(-v,n),.10)*.06;
  o=vec4(c*uDim,uCap>.5?.92:.94);
}"""

    /** Lichtdeeltjes zonder geheugen: plaats volgt uit nummer en fase. uMode: 0 stroom, 1 belletjes, 2 stof. */
    const val PARTICLE_VS = HEAD + """
uniform mat4 uVP; uniform float uPhase,uScale,uAmount,uTop,uBase; uniform int uMode; uniform vec3 uOrigin; uniform float uTime;
out float vA; out float vHot;
float h1(float n){ return fract(sin(n*91.345)*47453.5453); }
void main(){
  float i=float(gl_VertexID); float a=h1(i+1.),b=h1(i+31.),c=h1(i+77.); vec3 p; float size=.03; vA=step(c,uAmount); vHot=b;
  if(uMode==0){
    float t=fract(a+uPhase*(.75+.5*b)); float ang=i*2.399+t*5.; float u;
    if(t<.62){ u=t/.62; vec3 s=vec3(-4.6,uBase-.05,1.6),m=vec3(-1.6,uBase-.05,1.9),e=vec3(0.,uBase+.05,.0);
      p=mix(mix(s,m,u),mix(m,e,u),u); p+=vec3(0.,cos(ang),sin(ang))*(.02+.10*(1.-u)*b)+vec3(0.,.16*sin(u*3.14),0.); size=.022+.030*b; }
    else { u=(t-.62)/.38; float r=.10+.42*b; p=vec3(cos(ang*1.6)*r,mix(uBase+.1,uTop,u),sin(ang*1.6)*r); size=.018+.02*c; vA*=smoothstep(1.,.8,u)*.8; }
    vA*=smoothstep(0.,.10,t);
  } else if(uMode==1){
    float t=fract(a+uTime*(.05+.07*b)); float r=.50*sqrt(c); p=vec3(cos(i*2.4+t*2.)*r,mix(uBase+.05,uTop-.02,t),sin(i*2.4+t*2.)*r);
    size=.010+.014*b; vA=.55*smoothstep(1.,.9,t)*smoothstep(0.,.1,t);
  } else {
    p=vec3((a-.5)*9.,mix(-1.4,2.6,fract(b+uTime*.008*(c+.3))),(c-.5)*5.-.5); p.xz+=.25*sin(uTime*.2*(b+.4)+i); size=.011+.014*b; vA=.16+.22*a*(.5+.5*sin(uTime*(.5+c)+i));
  }
  vec4 q=uVP*vec4(p+uOrigin,1.); gl_Position=q; gl_PointSize=clamp(size*uScale/max(q.w,.1),1.,90.);
}"""

    const val PARTICLE_FS = HEAD + """
in float vA; in float vHot; out vec4 o; uniform vec3 uColor;
void main(){ vec2 p=gl_PointCoord*2.-1.; float d=dot(p,p); if(d>1.||vA<=0.) discard; float g=exp(-d*5.)*(1.-d);
  o=vec4(mix(uColor,vec3(1.),g*.6*vHot)*g*vA*2.4,0.); }"""

    /** Bliksemboogjes bij het aansluiten. */
    const val BOLT_VS = HEAD + """
uniform mat4 uVP; uniform vec3 uOrigin; uniform float uSeed,uBase,uTop,uWidth; out float vS;
float h1(float n){ return fract(sin(n*91.345)*47453.5453)-.5; }
vec3 at(float k){ float t=k/24.; float e=sin(t*3.1416); float s=uSeed*13.7; float j=fract(uSeed*.31);
  vec3 a=vec3(-2.4+j*.9,uBase-.02,1.2+j*.5),b=vec3(.5*sin(uSeed*2.1),mix(uBase,uTop,.4+.3*fract(uSeed*.37)),.62);
  return mix(a,b,t)+e*vec3(h1(k+s),h1(k*1.7+s+5.)+.7,h1(k*2.3+s+9.))*.42; }
void main(){ float k=float(gl_VertexID/2); float side=float(gl_VertexID&1)*2.-1.; vec3 p=at(k),q=at(k+1.);
  vec4 a=uVP*vec4(p+uOrigin,1.),b=uVP*vec4(q+uOrigin,1.); vec2 d=normalize(b.xy/b.w-a.xy/a.w+1e-5); vS=side;
  a.xy+=vec2(-d.y,d.x)*side*uWidth; gl_Position=a; }"""

    const val BOLT_FS = HEAD + """
in float vS; out vec4 o; uniform vec3 uColor; uniform float uFlash;
void main(){ float g=exp(-vS*vS*7.); o=vec4((uColor*.8+vec3(1.4)*pow(g,4.))*g*uFlash*2.6,0.); }"""

    /** Vlakke lichtboog van de wattmeter; uv.x loopt langs de schaal. */
    const val GAUGE_FS = HEAD + """
in vec3 vPos,vNor; in vec2 vUv; in vec3 vObj; out vec4 o;
uniform vec3 uGlow; uniform vec4 uP; uniform float uDim;
void main(){
  float e=smoothstep(0.,.15,vUv.y)*smoothstep(1.,.85,vUv.y); float seg=smoothstep(.5,.42,abs(fract(vUv.x*60.)-.5));
  float on=smoothstep(uP.x+.002,uP.x-.004,vUv.x); float tip=exp(-abs(vUv.x-uP.x)*26.)*on;
  float red=smoothstep(.72,.95,vUv.x); vec3 c=mix(uGlow,vec3(1.,.16,.05),red*.75);
  vec3 off=vec3(.018,.030,.032)+vec3(.05,.01,.006)*red;
  float peak=smoothstep(.006,.003,abs(vUv.x-uP.y))*step(.001,uP.y);
  o=vec4((mix(off,c*(.9+1.6*tip),on)*e*seg+vec3(1.,.62,.18)*2.*peak)*uDim,1.);
}"""

    /** Laadbeurten als staven: van start- tot eindniveau, kleur volgens het vermogen. */
    const val BAR_VS = HEAD + """
layout(location=0) in vec3 aPos; layout(location=1) in vec3 aNor;
uniform mat4 uVP,uModel; uniform vec4 uBar[48]; uniform vec4 uHalf; out vec3 vPos,vNor; out vec3 vL; out float vW; out float vSel; out float vFade;
void main(){
  vec4 b=uBar[gl_InstanceID]; float lo=b.y,hi=max(b.z,b.y+.10); vec3 half_=vec3(uHalf.x,(hi-lo)*.5,uHalf.y); float r=uHalf.z;
  vec3 p=aPos*(half_-r)+aNor*r; p+=vec3(b.x,(hi+lo)*.5,0.);
  vec4 w=uModel*vec4(p,1.); vPos=w.xyz; vNor=mat3(uModel)*aNor; vL=vec3(aPos.x,(p.y-lo)/(hi-lo),p.y);
  vW=abs(b.w); vSel=step(b.w,-.0001); vFade=smoothstep(3.6,2.4,abs(b.x)); gl_Position=uVP*w;
}"""

    const val BAR_FS = HEAD + ENV + """
in vec3 vPos,vNor,vL; in float vW,vSel,vFade; out vec4 o; uniform vec3 uEye; uniform float uDim,uTime;
void main(){
  vec3 v=normalize(uEye-vPos); vec3 n=normalize(vNor); float nv=clamp(dot(n,v),0.,1.);
  vec3 a=vec3(.10,.42,1.),b=vec3(.06,.90,.50),c=vec3(1.,.50,.08); vec3 g=vW<.5?mix(a,b,vW*2.):mix(b,c,vW*2.-1.);
  float edge=pow(1.-nv,2.5); float core=.30+.55*vL.y; vec3 col=g*core*(.55+vSel*1.1)+g*edge*.9;
  col+=g*smoothstep(.93,1.,vL.y)*1.0+env(reflect(-v,n),.12)*.16;
  col*=1.-.35*smoothstep(.07,.02,abs(fract(vL.z*4.)-.5))*(1.-vSel);
  o=vec4(col*uDim*vFade,1.);
}"""

    /** Verkleinen voor de gloed; de eerste stap houdt alleen het felle licht over. */
    const val DOWN_FS = HEAD + """
in vec2 vUv; out vec4 o; uniform sampler2D uTex; uniform vec2 uPx; uniform float uCut;
void main(){ vec3 c=texture(uTex,vUv).rgb*4.; c+=texture(uTex,vUv+uPx).rgb; c+=texture(uTex,vUv-uPx).rgb;
  c+=texture(uTex,vUv+vec2(uPx.x,-uPx.y)).rgb; c+=texture(uTex,vUv+vec2(-uPx.x,uPx.y)).rgb; c/=8.;
  float l=max(c.r,max(c.g,c.b)); c*=uCut>0.?smoothstep(uCut*.5,uCut*1.6,l):1.; o=vec4(min(c,vec3(12.)),1.); }"""

    const val UP_FS = HEAD + """
in vec2 vUv; out vec4 o; uniform sampler2D uTex; uniform vec2 uPx;
void main(){ vec3 c=texture(uTex,vUv+vec2(-2.*uPx.x,0.)).rgb+texture(uTex,vUv+vec2(2.*uPx.x,0.)).rgb
  +texture(uTex,vUv+vec2(0.,2.*uPx.y)).rgb+texture(uTex,vUv-vec2(0.,2.*uPx.y)).rgb;
  c+=2.*(texture(uTex,vUv+uPx).rgb+texture(uTex,vUv-uPx).rgb+texture(uTex,vUv+vec2(uPx.x,-uPx.y)).rgb+texture(uTex,vUv+vec2(-uPx.x,uPx.y)).rgb);
  o=vec4(c/12.,1.); }"""

    /** Filmische kleuren, gloed, vignet en wat korrel tegen kleurbanden. */
    const val FINAL_FS = HEAD + NOISE + """
in vec2 vUv; out vec4 o; uniform sampler2D uTex,uBloom; uniform float uTime;
vec3 aces(vec3 x){ return clamp(x*(2.51*x+.03)/(x*(2.43*x+.59)+.14),0.,1.); }
void main(){
  vec3 c=texture(uTex,vUv).rgb+texture(uBloom,vUv).rgb*.34; vec2 q=vUv-.5; c*=1.-dot(q,q)*.75;
  c=pow(aces(c*1.15),vec3(1./2.2)); c+=(hash(gl_FragCoord.xy+fract(uTime)*61.)-.5)*.018; o=vec4(c,1.);
}"""
}
