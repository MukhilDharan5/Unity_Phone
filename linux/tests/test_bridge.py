#!/usr/bin/env python3
"""Real rustls transport, public D-Bus and production asynchronous Phone client."""
import copy,json,sys,time,unittest
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT.parent/'Unity_Linux/tests'));sys.path.insert(0,str(ROOT/'linux'))
import integration as h
from unity_phone import Bridge,GLib
class PhoneBridge(unittest.TestCase):
 cli=h.Integration.__dict__['cli'];call=h.Integration.__dict__['call']
 @classmethod
 def setUpClass(cls):h.Integration.setUpClass.__func__(cls)
 @classmethod
 def start_daemon(cls):h.Integration.start_daemon.__func__(cls)
 @classmethod
 def tearDownClass(cls):h.Integration.tearDownClass.__func__(cls)
 def wait(self,predicate,timeout=5):
  end=time.monotonic()+timeout
  while time.monotonic()<end:
   while GLib.MainContext.default().pending():GLib.MainContext.default().iteration(False)
   value=predicate()
   if value:return value
   time.sleep(.002)
  self.fail('Timed out waiting for Phone bridge')
 def test_actual_client_full_rpc_push_latency_and_revocation(self):
  info=json.loads(self.cli('discover').stdout);peer=h.Peer(self.port,info['fingerprint']);self.cli('pair',h.DEVICE);secret=peer.read()['secret'];peer.close();peer=h.Peer(self.port,info['fingerprint'],secret)
  path='/org/unityconnect/devices/d_'+h.DEVICE;errors=[];updates=[]
  client=Bridge(lambda:updates.append(time.perf_counter()),errors.append)
  name=self.wait(lambda:next((r['bus_name'] for r in json.loads(self.cli('clients').stdout) if r['name']=='Unity Phone'),None));self.cli('authorize',name)
  self.wait(lambda:client.approved and path in client.devices)
  state={'source':'unity_phone','integration_state':'connected','backend':'android_telecom','calls':[{'id':'ab'*16,'state':'ringing','number':'123','name':'Person','connect_time':0,'can_hold':True,'conference':False}], 'muted':False,'route':'phone','routes':['phone','speaker'],'phone_state':{'apiVersion':2,'calls':[{'id':'12345678-1234-1234-1234-123456789abc','state':2,'canAnswer':True,'canEnd':True,'capabilities':65}],'muted':False,'endpoints':[]}}
  samples=[]
  for sequence in range(1,26):
   state['phone_event']={'version':1,'event':'CALL_RINGING','sequence':sequence,'timestamp':int(time.time()*1000),'data':{}}
   started=time.perf_counter();peer.event('call_control',state)
   self.wait(lambda:client.devices.get(path,{}).get('state',{}).get('call_control',{}).get('phone_event',{}).get('sequence')==sequence)
   samples.append((time.perf_counter()-started)*1000)
  self.assertTrue(client.ready(path));results=[]
  args={'callId':'12345678-1234-1234-1234-123456789abc'};client.execute(path,'mergeCall',args,results.append,errors.append)
  self.wait(lambda:bool(client.operations));command=peer.read();self.assertEqual(command['data'],{'method':'mergeCall','args':args});self.assertEqual(command['action'],'phone')
  peer.send({'type':'result','id':command['id'],'ok':True,'data':{'method':'mergeCall','result':{'submitted':True}},'error':''});self.wait(lambda:results);self.assertEqual(results,[{'submitted':True}])
  # A reply from a previous phone session cannot update a reconnecting frontend.
  results.clear();client.execute(path,'getContact',{'contactId':'7'},results.append,errors.append);self.wait(lambda:bool(client.operations));command=peer.read()
  self.assertFalse(errors,errors);peer.close();self.wait(lambda:not client.devices.get(path,{}).get('connected',False));self.assertFalse(client.ready(path));self.assertEqual(client.devices.get(path,{}).get('state',{}),{})
  self.cli('authorize',name,'--revoke');self.wait(lambda:not client.approved);self.assertFalse(client.devices);self.assertFalse(results)
  metrics={'transport':'loopback TLS + unityd + session D-Bus + production Phone Bridge','samples':len(samples),'median_ms':round(sorted(samples)[len(samples)//2],2),'p95_ms':round(sorted(samples)[int(len(samples)*.95)-1],2),'max_ms':round(max(samples),2),'physical_phone_latency':'not measured'}
  (ROOT/'linux/latency-results.json').write_text(json.dumps(metrics,indent=2)+'\n');print(json.dumps(metrics));self.assertLess(max(samples),1000)
if __name__=='__main__':unittest.main(verbosity=2)
