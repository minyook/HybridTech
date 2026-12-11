import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:net';
import {spawn} from 'node:child_process';
import {mkdtemp,writeFile,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createWork,transitionWork,blankInspection,inspectionItems} from '../server/work.ts';
import {createWorkStore} from '../server/store.ts';
import {createWorkMiddleware} from '../server/api.ts';
import {createServer as createHttpServer} from 'node:http';

test('real HTTP API delivers a worker sensor event to the authenticated supervisor and preserves role checks',async()=>{
  const now=Date.parse('2026-12-08T03:00:00Z');
  const store=createWorkStore(':memory:',()=>now);
  const handle=createWorkMiddleware(store);
  const server=createHttpServer((req,res)=>void handle(req,res,()=>{res.statusCode=404;res.end();}));
  try{
    await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
    const origin=`http://127.0.0.1:${server.address().port}`;
    function client(){
      let cookie='';
      async function call(path,body,csrf){
        const response=await fetch(origin+path,{method:body?'POST':'GET',headers:{Cookie:cookie,...(body?{'Content-Type':'application/json','X-FieldGuard-CSRF':csrf}: {})},...(body?{body:JSON.stringify(body)}:{})});
        const next=response.headers.get('set-cookie');if(next)cookie=next.split(';')[0];
        return {status:response.status,value:await response.json()};
      }
      return {get:path=>call(path),post:async(path,body)=>{
        const session=await call('/api/session');
        return call(path,body,session.value.csrf);
      }};
    }
    const worker=client(),supervisor=client(),other=client();
    const created=await worker.post('/api/work-orders',{name:'작업자',details:{site:'A현장',location:'맨홀',task:'내부 점검'}});
    assert.equal(created.status,201);let order=created.value;
    assert.equal((await supervisor.get('/api/work-orders?view=supervisor')).status,401);
    const grant=await supervisor.post('/api/supervisor/register',{code:store.todayCode().code});assert.equal(grant.status,200);
    async function advance(actor,view,action){
      const result=await actor.post(`/api/work-orders/${order.id}/actions`,{view,name:'시연',revision:order.revision,action});
      if(result.status===200)order=result.value;
      return result;
    }
    assert.equal((await advance(worker,'worker',{type:'approve'})).status,403);
    const inspection={...blankInspection(),checked:inspectionItems.map(x=>x.key),gas:{o2:20.9,h2s:0,co:2,co2:.04},device:'test-01',measuredAt:new Date(now).toISOString(),validUntil:new Date(now+3600000).toISOString(),watcher:'감시인',contact:'무전'};
    assert.equal((await advance(supervisor,'supervisor',{type:'save-inspection',inspection})).status,200);
    assert.equal((await advance(supervisor,'supervisor',{type:'approve'})).status,200);
    assert.equal((await advance(worker,'worker',{type:'enter',acknowledged:true})).status,200);
    assert.equal((await advance(worker,'worker',{type:'start-ai',aiReady:true})).status,200);
    const danger={type:'sensor-event',eventId:'http-danger',deviceId:'test-01',level:'CRITICAL',summary:'시연 · 산소 17.5% · 문서 24쪽 기준 이탈'};
    assert.equal((await advance(other,'worker',danger)).status,403);
    assert.equal((await advance(worker,'worker',{...danger,level:'SAFE'})).status,400);
    assert.equal((await advance(worker,'worker',danger)).status,200);
    assert.equal(order.status,'alarm');const revision=order.revision;
    assert.equal((await advance(worker,'worker',danger)).status,200);assert.equal(order.revision,revision);
    const received=await supervisor.get('/api/work-orders?view=supervisor');
    assert.equal(received.status,200);assert.equal(received.value[0].status,'alarm');
    assert.ok(received.value[0].events.some(x=>x.action==='sensor-event'&&x.message.includes('17.5%')));
    assert.equal((await advance(worker,'worker',{...danger,eventId:'http-recovery',level:'WITHIN',summary:'시연 수치 복귀'})).status,200);
    assert.equal(order.status,'alarm');
    assert.equal((await advance(worker,'worker',{type:'evacuate',location:'외부 집결지'})).status,200);
    assert.equal((await advance(supervisor,'supervisor',{type:'close',note:'시연 종료'})).status,200);
    assert.equal(order.status,'closed');
  }finally{
    server.closeAllConnections();await new Promise(resolve=>server.close(resolve));store.close();
  }
});

test('all eight stages preserve authority, danger latch and idempotent sensor delivery',()=>{
  const worker={id:'w1',name:'작업자',role:'worker'};
  const supervisor={id:'s1',name:'감독관',role:'supervisor'};
  const other={id:'w2',name:'다른 작업자',role:'worker'};
  const now=new Date('2026-12-08T03:00:00Z');
  let order=createWork(worker,{site:'A현장',location:'맨홀',task:'내부 점검'},now);
  assert.throws(()=>transitionWork(order,worker,{type:'approve'},now));
  const inspection={...blankInspection(),checked:inspectionItems.map(x=>x.key),gas:{o2:20.9,h2s:0,co:2,co2:.04},device:'test-01',measuredAt:now.toISOString(),validUntil:new Date(+now+3600000).toISOString(),watcher:'감시인',contact:'현장 무전'};
  order=transitionWork(order,supervisor,{type:'save-inspection',inspection},now);
  order=transitionWork(order,supervisor,{type:'approve'},now);
  order=transitionWork(order,worker,{type:'enter',acknowledged:true},now);
  order=transitionWork(order,worker,{type:'start-ai',aiReady:false},now);
  const event=(eventId,level)=>({type:'sensor-event',eventId,deviceId:'test-01',level,summary:'시연 데이터 · 문서 기준 안내 · 24쪽'});
  assert.throws(()=>transitionWork(order,other,event('other','DANGER'),now));
  assert.throws(()=>transitionWork(order,supervisor,event('supervisor','DANGER'),now));
  order=transitionWork(order,worker,event('normal','WITHIN'),now);
  order=transitionWork(order,worker,event('warning','WARNING'),now);
  assert.equal(order.status,'supporting');
  order=transitionWork(order,worker,event('danger','DANGER'),now);
  assert.equal(order.status,'alarm');
  assert.deepEqual(transitionWork(order,worker,event('danger','DANGER'),now),order);
  order=transitionWork(order,worker,event('recovered','WITHIN'),now);
  assert.equal(order.status,'alarm');
  order=transitionWork(order,worker,{type:'evacuate',location:'외부 집결지'},now);
  order=transitionWork(order,supervisor,{type:'close',note:''},now);
  assert.equal(order.status,'closed');
  assert.equal(transitionWork(order,worker,event('late','DANGER'),now).status,'closed');
});

test('sender replays arbitrary concentrations over real TCP with test marking and no supplied alarm',async()=>{
  const directory=await mkdtemp(join(tmpdir(),'fieldguard-gas-demo-'));
  const readings=[],hellos=[];
  const sockets=new Set();
  const server=createServer(socket=>{
    sockets.add(socket);socket.setEncoding('utf8');let buffer='';
    socket.on('data',data=>{
      buffer+=data;let end;
      while((end=buffer.indexOf('\n'))>=0){
        const frame=JSON.parse(buffer.slice(0,end));buffer=buffer.slice(end+1);
        if(frame.type==='hello'){hellos.push(frame);socket.write('{"type":"welcome"}\n');}
        else if(frame.type==='reading'){readings.push(frame);socket.write(JSON.stringify({type:'ack',seq:frame.seq,accepted:true})+'\n');}
      }
    });
    socket.on('close',()=>sockets.delete(socket));
  });
  try{
    await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
    const file=join(directory,'scenario.json');
    await writeFile(file,JSON.stringify({stages:[
      {afterSeconds:0,o2Percent:20.9,co2Percent:.04},
      {afterSeconds:.5,o2Percent:17.5,h2sPpm:12,coPpm:35,co2Percent:1.6,lelPercent:12},
      {afterSeconds:1.2,pause:true}
    ]}));
    const child=spawn(process.execPath,['tools/wifi-ap-sender.mjs','--host','127.0.0.1','--port',String(server.address().port),'--count','1','--interval','100','--seconds','2','--scenario',file],
      {cwd:process.cwd(),env:{...process.env,FIELDGUARD_AP_TOKEN:'local-test-fixture'},windowsHide:true});
    let output='',errors='';child.stdout.on('data',x=>output+=x);child.stderr.on('data',x=>errors+=x);
    const code=await new Promise((resolve,reject)=>{child.on('error',reject);child.on('exit',resolve);});
    assert.equal(code,0,errors);
    assert.equal(hellos[0].test,true);
    assert.ok(readings.some(x=>x.o2Percent===20.9));
    assert.ok(readings.some(x=>x.o2Percent===17.5&&x.co2Percent===1.6));
    assert.ok(readings.every(x=>x.alarm==='none'));
    assert.ok(!output.includes('local-test-fixture'));
    assert.ok(JSON.parse(output).accepted>=8);
  }finally{
    for(const socket of sockets)socket.destroy();
    await new Promise(resolve=>server.close(resolve));
    await rm(directory,{recursive:true,force:true});
  }
});
