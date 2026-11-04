#!/usr/bin/env python3
"""Exercise native libadwaita widgets with a deterministic phone transport."""
import base64, copy, json
from pathlib import Path
import sys,time,unittest
import gi
gi.require_version("Graphene","1.0")
from gi.repository import Graphene
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'linux'))
import unity_phone as p
from unity_phone import Adw,Gio,GLib,Gtk
PATH='/org/unityconnect/devices/d_'+'ab'*16
CID='12345678-1234-1234-1234-123456789abc'
CONTACT={'id':'7','name':'Ada Lovelace','number':'+441234','starred':True,'fields':[{'mime':p.PHONE_MIME,'value':'+441234','label':'Mobile','type':2}], 'accounts':[{'rawId':'9','account':'Device','type':None,'writable':True}],'groups':['Friends']}
SETTINGS={'theme':'system','dynamic':True,'showNumbers':True,'defaultPhone':True,'defaultSim':'','speedDials':{'2':'+441234'},'permissions':{'contacts':True,'editContacts':True,'history':True,'editHistory':True}}
CALL={'id':CID,'state':2,'status':'Ringing','name':'Ada Lovelace','number':'+441234','simLabel':'Personal SIM','direction':1,'connectedAt':0,'capabilities':65,'canAnswer':True,'canEnd':True,'canHold':False,'canResume':False,'canMerge':False,'canSplit':False,'canSwap':False,'parentId':None,'children':[],'conferenceable':[],'accountChoices':['sim1'],'disconnectReason':''}
def pump(seconds=.1):
 end=time.monotonic()+seconds
 while time.monotonic()<end:
  while GLib.MainContext.default().pending():GLib.MainContext.default().iteration(False)
  time.sleep(.002)
def widgets(root):
 yield root
 child=root.get_first_child() if isinstance(root,Gtk.Widget) else None
 while child:
  yield from widgets(child);child=child.get_next_sibling()
def find(root,cls,title):
 return next(w for w in widgets(root) if isinstance(w,cls) and (w.get_label() if isinstance(w,Gtk.Button) else w.get_title() if isinstance(w,Adw.PreferencesRow) else '')==title)
def click(root,title):
 w=find(root,Gtk.Button,title);assert w.get_sensitive(),title;w.emit('clicked');pump();return w
def screenshot(win,name):
 node=None
 for attempt in range(30):
  win.queue_draw();pump(.15)
  paintable=Gtk.WidgetPaintable.new(win);snapshot=Gtk.Snapshot();paintable.snapshot(snapshot,win.get_width(),win.get_height());node=snapshot.to_node()
  if node is not None:break
 if node is None:raise AssertionError('GTK display did not allocate screenshot '+name)
 image=win.get_renderer().render_texture(node,Graphene.Rect().init(0,0,win.get_width(),win.get_height()))
 directory=ROOT/'linux/screenshots';directory.mkdir(exist_ok=True);image.save_to_png(str(directory/(name+'.png')))
class FakeBridge:
 def __init__(self,changed,error):
  self.changed,self.error=changed,error;self.approved=True;self.commands=[];self.defer=False;self.delayed=[]
  self.devices={PATH:{'id':'ab'*16,'name':'Pixel · Unity Phone','connected':True,'capabilities':{'call_control':{'id':'call_control','status':'available','reason':''}},'state':{'call_control':{'source':'unity_phone','integration_state':'connected','calls':[],'phone_state':{'apiVersion':2,'calls':[],'muted':False,'endpoints':[{'id':'ear','name':'Phone earpiece','type':1},{'id':'spk','name':'Speaker','type':4},{'id':'headset','name':'Paired headset','type':2}],'currentEndpointId':'ear','canAddCall':True}}}}}
 def ready(self,path):return self.approved and self.devices.get(path,{}).get('connected',False)
 def refresh(self):self.changed()
 def enable(self,path):self.changed()
 def execute(self,path,method,args=None,done=None,failed=None):
  self.commands.append((method,copy.deepcopy(args or {})))
  result={'getPhoneSettings':SETTINGS,'getSimAccounts':[{'id':'sim1','label':'Personal SIM','enabled':True}],'getContacts':{'items':[CONTACT],'nextOffset':None},'getFavoriteContacts':{'items':[CONTACT],'nextOffset':None},'searchContacts':{'items':[CONTACT],'nextOffset':None},'getRecentCalls':{'items':[{'id':'10','number':'+441234','name':'Ada Lovelace','timestamp':time.time()*1000,'duration':42,'type':3}],'nextOffset':None},'getContact':CONTACT,'getContactPhoto':{},'getCallPhoto':{'photo':base64.b64encode((ROOT.parent/'Unity_Linux/tests/fixtures/preview.jpg').read_bytes()).decode()},'getContactDraft':{'first':'Ada','last':'Lovelace','display':'Ada Lovelace','fields':CONTACT['fields'],'hasPhoto':False},'getContactGroups':[{'id':'2','title':'Friends','member':True,'readOnly':False}],'saveContact':{'contactId':'7'}}.get(method,{'submitted':True})
  if done:
   cb=lambda:(done(copy.deepcopy(result)),False)[1]
   if self.defer:self.delayed.append(cb)
   else:GLib.idle_add(cb)
 def transport(self,path,action,data=None,done=None,failed=None):
  self.commands.append((action,copy.deepcopy(data or {})))
  if done:GLib.idle_add(lambda:(done({'devices':[{'address':'AA:BB:CC:DD:EE:FF','name':'Pixel'}],'outputs':[{'id':'speaker','name':'Laptop speakers'}],'microphones':[{'id':'mic','name':'Laptop microphone'}]}),False)[1])
 def call(self,*_,**__):pass
class PhoneUI(unittest.TestCase):
 def test_complete_mirror_and_disconnect(self):
  app=p.App(FakeBridge);app.register(None);app.show_phone();pump(.3);win=app.window;bridge=app.bridge
  self.assertIsInstance(win,Adw.ApplicationWindow);self.assertEqual(len(win.pages),5);self.assertEqual(win.path,PATH);self.assertEqual(len(win.items['recents']),1)
  win.nav.select_row(win.nav.get_row_at_index(1));pump();self.assertEqual(win.items['contacts'][0]['name'],'Ada Lovelace')
  win.search.set_text('Ada');pump(.5);self.assertIn(('searchContacts',{'offset':0,'limit':50,'query':'Ada'}),bridge.commands)
  win.nav.select_row(win.nav.get_row_at_index(2));pump();self.assertTrue(win.items['favorites'][0]['starred']);screenshot(win,'favorites')
  win.nav.select_row(win.nav.get_row_at_index(3));pump();win.number.set_text('+44123');click(win.pages['keypad'],'Call');self.assertEqual(bridge.commands[-1],('placeCall',{'number':'+44123'}))
  win.speed_dial('2');pump();self.assertEqual(bridge.commands[-1][1]['number'],'+441234')
  win.nav.select_row(win.nav.get_row_at_index(4));pump();self.assertIn('showNumbers',win.settings)
  # Activating a contact row opens its full card; quick actions target the phone.
  win.contacts.get_row_at_index(0).emit('activated');pump();card=win.get_visible_dialog();self.assertTrue(card)
  def quick(tooltip):return next(w for w in widgets(card.get_child()) if isinstance(w,Gtk.Button) and w.get_tooltip_text()==tooltip)
  quick('Call').emit('clicked');pump();self.assertEqual(bridge.commands[-1],('placeCall',{'number':'+441234'}))
  quick('Message').emit('clicked');pump();self.assertEqual(bridge.commands[-1],('composeSms',{'number':'+441234'}))
  quick('Remove from favorites').emit('clicked');pump();self.assertIn(('setContactFavorite',{'contactId':'7','starred':False}),bridge.commands)
  self.assertTrue(quick('Add to favorites').get_sensitive());self.assertTrue(quick('Edit').get_sensitive())
  screenshot(win,'contact-card');card.close();pump()
  multi=dict(CONTACT,fields=[CONTACT['fields'][0],dict(CONTACT['fields'][0],value='+449999',label='Work')])
  win.contact_number_action(multi,'message');pump();chooser=win.get_visible_dialog()
  find(chooser.get_child(),Adw.ActionRow,'+449999').emit('activated');pump();self.assertEqual(bridge.commands[-1],('composeSms',{'number':'+449999'}))
  if win.get_visible_dialog():win.get_visible_dialog().close();pump()
  # Providers with no writable flag still expose the card and a phone-editor action.
  original_accounts=CONTACT['accounts'];CONTACT['accounts']=[dict(original_accounts[0],writable=False,writableKnown=False)]
  win.open_contact('7');pump();unknown=win.get_visible_dialog()
  next(w for w in widgets(unknown.get_child()) if isinstance(w,Gtk.Button) and w.get_tooltip_text()=='Edit on phone').emit('clicked');pump()
  self.assertEqual(bridge.commands[-1],('editContactOnPhone',{'contactId':'7'}));CONTACT['accounts']=original_accounts
  win.edit_contact(contact_id='7');pump();editor=win.get_visible_dialog();self.assertTrue(editor)
  self.assertEqual(find(editor.get_child(),Adw.EntryRow,'First name').get_text(),'Ada')
  find(editor.get_child(),Adw.EntryRow,'Display name').set_text('Ada Byron');click(editor.get_child(),'Save contact');pump()
  saved=next(args for method,args in reversed(bridge.commands) if method=='saveContact');self.assertEqual(saved['display'],'Ada Byron');self.assertEqual(saved['contactId'],'7');self.assertEqual(saved['fields'][0]['type'],2)
  if win.get_visible_dialog():win.get_visible_dialog().close();pump()
  win.contact_groups(CONTACT);pump();dialog=win.get_visible_dialog();self.assertIsInstance(find(dialog.get_child(),Adw.SwitchRow,'Friends'),Adw.SwitchRow);dialog.close();pump()
  win.link_contact(CONTACT);pump();self.assertTrue(win.get_visible_dialog());win.get_visible_dialog().close();pump()
  control=bridge.devices[PATH]['state']['call_control'];state=control['phone_state'];state['calls']=[copy.deepcopy(CALL)];control['calls']=[{'id':'ab'*16,'state':'ringing'}]
  start=time.perf_counter();app.changed();pump(.05);call=app.call_windows[PATH];self.assertTrue(call.get_visible());self.assertLess(time.perf_counter()-start,.5)
  click(call.primary,'Answer');self.assertEqual(bridge.commands[-1],('answerCall',{'callId':CID}))
  click(call.primary,'Decline');self.assertEqual(bridge.commands[-1][0],'rejectCall')
  active=state['calls'][0];active.update(state=4,status='Active',canAnswer=False,canHold=True,canMerge=True,connectedAt=int((time.time()-65)*1000),canSwap=True)
  app.changed();pump();self.assertEqual(call.elapsed_label.get_label(),'01:05');screenshot(call,'active-call')
  for title,method in [('Hold','holdCall'),('Mute','setMuted'),('Swap','swapCalls'),('Merge calls','mergeCall')]:click(call.body,title);self.assertEqual(bridge.commands[-1][0],method)
  click(call.body,'Keypad');self.assertTrue(call.keypad_open);screenshot(call,'call-keypad');call.start_tone('#');pump();call.stop_tone();pump();self.assertEqual(bridge.commands[-2][0],'sendDtmf');self.assertEqual(bridge.commands[-1][0],'stopDtmf')
  call.show_audio();pump();dialog=call.get_visible_dialog();find(dialog.get_child(),Adw.ActionRow,'Paired headset').emit('activated');pump();self.assertEqual(bridge.commands[-1],('setAudioEndpoint',{'endpointId':'headset'}))
  active.update(state=3,status='Held',canHold=False,canResume=True);app.changed();pump();click(call.body,'Resume');self.assertEqual(bridge.commands[-1][0],'resumeCall')
  active.update(state=8,status='Choose SIM',canResume=False);app.changed();pump();find(call.body,Adw.ActionRow,'Personal SIM').emit('activated');pump();self.assertEqual(bridge.commands[-1],('selectCallAccount',{'callId':CID,'simId':'sim1'}))
  active.update(state=4,status='Active',canHold=True,children=['22345678-1234-1234-1234-123456789abc'],conference=True)
  child=dict(CALL,id=active['children'][0],parentId=CID,state=4,canSplit=True,canAnswer=False);state['calls'].append(child);state['postDialWait']={'callId':CID,'digits':'123'};app.changed();pump()
  click(call.body,'Separate');self.assertEqual(bridge.commands[-1],('splitCall',{'callId':child['id']}));click(call.body,'Send');self.assertEqual(bridge.commands[-1],('continuePostDial',{'callId':CID,'proceed':True}))
  click(call.primary,'End call');self.assertEqual(bridge.commands[-1],('endCall',{'callId':CID}))
  # A stale Bluetooth snapshot cannot start computer audio for another headset.
  app.audio_pending[PATH]={'address':'AA:BB:CC:DD:EE:FF','selection':{'output':'','microphone':''},'deadline':time.monotonic()+5,'version':5,'target':'11:22:33:44:55:66'}
  state['audioSelectionVersion']=5;state['bluetoothAddress']='22:33:44:55:66:77';control['route']='bluetooth'
  mark=len(bridge.commands);app.changed();pump();self.assertFalse(any(method=='audio_start' for method,_ in bridge.commands[mark:]));self.assertIn(PATH,app.audio_pending)
  state['audioSelectionVersion']=6;app.changed();pump();self.assertNotIn(PATH,app.audio_pending)
  app.audio_pending[PATH]={'address':'AA:BB:CC:DD:EE:FF','selection':{'output':'','microphone':''},'deadline':time.monotonic()+5,'version':7,'target':'11:22:33:44:55:66'}
  state['audioSelectionVersion']=7;state['bluetoothAddress']='11:22:33:44:55:66';app.changed();pump();self.assertEqual(bridge.commands[-1][0],'audio_start');self.assertNotIn(PATH,app.audio_pending)
  active['photoUri']='content://contacts/7/photo';app.changed();pump();self.assertTrue(call.photo_data)
  win.nav.select_row(win.nav.get_row_at_index(1));pump();bridge.defer=True;win.load_list('contacts')
  bridge.devices[PATH]['connected']=False;app.changed();pump();self.assertFalse(win.items);self.assertFalse(call.current)
  for cb in bridge.delayed:cb()
  pump();self.assertFalse(win.items);self.assertFalse(app.phone_settings);bridge.defer=False
  bridge.devices[PATH]['connected']=True;app.changed();pump();bridge.approved=False;app.changed();pump();self.assertFalse(win.items);self.assertFalse(app.live_ids)
  source=(ROOT.parent/'Unity_Linux/unity-gtk/unity.py').read_text()
  for old in ['class CallPanel','def build_calls','def show_call_popup',"'page-calls'","self.add_main_option('call-popup'"]:self.assertNotIn(old,source)
  for w in list(app.call_windows.values()):w.close()
  win.destroy();app.window=None;app.quit();pump();print('Native mirror UI and phone-owned call controls verified.')
if __name__=='__main__':unittest.main(verbosity=2)
