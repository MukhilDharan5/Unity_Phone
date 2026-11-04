#!/usr/bin/env python3
"""Unity Phone for GNOME. All phone operations use Unity's public D-Bus bridge."""
import base64
import datetime as dt
import json
from pathlib import Path
import sys
import time
import gi

gi.require_version('Gtk', '4.0')
gi.require_version('Adw', '1')
from gi.repository import Adw, Gdk, GdkPixbuf, Gio, GLib, Gtk, Pango

BUS = 'org.unityconnect'
ROOT = '/org/unityconnect/Manager'
DEVICE = 'org.unityconnect.Device1'
PHONE_MIME = 'vnd.android.cursor.item/phone_v2'
FIELD_TYPES = [('Phone', PHONE_MIME), ('Email', 'vnd.android.cursor.item/email_v2'),
    ('Organization', 'vnd.android.cursor.item/organization'), ('Address', 'vnd.android.cursor.item/postal-address_v2'),
    ('Birthday', 'vnd.android.cursor.item/contact_event'), ('Notes', 'vnd.android.cursor.item/note'),
    ('Website', 'vnd.android.cursor.item/website')]
CSS = '''
.phone-content { padding: 24px; }
.phone-key { min-width: 64px; min-height: 48px; padding: 0; font-size: 24px; border-radius: 18px; }
.phone-number { font-size: 28px; font-weight: 500; }
.call-name { font-size: 28px; font-weight: 700; }
.call-primary { min-height: 48px; border-radius: 24px; }
.call-card { padding: 18px; }
.contact-action { min-width: 56px; min-height: 56px; padding: 0; border-radius: 50%; }
'''


def valid_device(value):
    return isinstance(value, str) and len(value) == 32 and all(c in '0123456789abcdef' for c in value)


def duration(seconds):
    seconds = max(0, int(seconds)); minutes, seconds = divmod(seconds, 60); hours, minutes = divmod(minutes, 60)
    return f'{hours}:{minutes:02d}:{seconds:02d}' if hours else f'{minutes:02d}:{seconds:02d}'


def text(value='', css=None, **kwargs):
    kwargs.setdefault('xalign',0)
    widget = Gtk.Label(label=str(value), **kwargs)
    if css: widget.add_css_class(css)
    if kwargs.get('wrap'): widget.set_wrap_mode(Pango.WrapMode.WORD_CHAR)
    return widget


def button(title, callback, css=None, icon=None):
    widget = Gtk.Button(label=title) if not icon else Gtk.Button(icon_name=icon, tooltip_text=title)
    widget.connect('clicked', lambda *_: callback())
    if css: widget.add_css_class(css)
    return widget


def clear(box):
    while box.get_first_child(): box.remove(box.get_first_child())


def group(title, description=''):
    return Adw.PreferencesGroup(title=title, description=description)


def row(title, subtitle='', action=None, icon=None):
    item = Adw.ActionRow(title=str(title), subtitle=str(subtitle))
    item.set_title_lines(2); item.set_subtitle_lines(3)
    item.set_use_markup(False)
    if icon: item.add_prefix(Gtk.Image(icon_name=icon))
    if action:
        item.set_activatable(True); item.connect('activated', lambda *_: action())
        item.add_suffix(Gtk.Image(icon_name='go-next-symbolic'))
    return item


def scrolled(child, clamp=760):
    scroll = Gtk.ScrolledWindow(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True)
    box = Adw.Clamp(maximum_size=clamp, tightening_threshold=500); box.set_child(child); scroll.set_child(box)
    return scroll


def content_box():
    box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=24, valign=Gtk.Align.START)
    box.add_css_class('phone-content'); return box


def keypad(pressed, released=None, speed=None):
    grid = Gtk.Grid(column_homogeneous=True, column_spacing=10, row_spacing=10, halign=Gtk.Align.CENTER)
    for index, digit in enumerate('123456789*0#'):
        key = Gtk.Button(label=digit, tooltip_text=f'{digit}' + (' · hold for speed dial' if speed and digit in '23456789' else ''))
        key.add_css_class('phone-key')
        if released:
            gesture = Gtk.GestureClick(); gesture.set_button(1)
            gesture.connect('pressed', lambda _, n, x, y, d=digit: pressed(d))
            gesture.connect('released', lambda _, n, x, y: released())
            gesture.connect('cancel', lambda *_: released()); key.add_controller(gesture)
            key.connect('activate', lambda _, d=digit: (pressed(d), GLib.timeout_add(180, lambda: (released(), False)[1])))
        else:
            key.connect('clicked', lambda _, d=digit: pressed(d))
            if digit == '0':
                hold = Gtk.GestureLongPress(); hold.connect('pressed', lambda *_: pressed('+')); key.add_controller(hold)
            elif speed and digit in '23456789':
                hold = Gtk.GestureLongPress(); hold.connect('pressed', lambda _, x, y, d=digit: speed(d)); key.add_controller(hold)
        grid.attach(key, index % 3, index // 3, 1, 1)
    return grid


class Bridge:
    """One event-driven session, revocable grants, generation-bound operations."""
    def __init__(self, changed, error):
        self.changed, self.error = changed, error
        self.bus = None; self.approved = False; self.devices = {}; self.operations = {}
        self.pending = self.again = False; self.epoch = 0; self.requested = False
        self.device_pending = set(); self.device_dirty = set(); self.sessions = {}
        Gio.bus_get(Gio.BusType.SESSION, None, self.connected)

    def call(self, path, interface, method, signature='()', args=(), done=None, failed=None):
        if not self.bus:
            (failed or self.error)('Unity is not connected to the session bus.'); return
        def finished(source, result):
            try:
                values = source.call_finish(result).unpack()
                if done: done(values[0] if len(values) == 1 else values)
            except GLib.Error as error: (failed or self.error)(error.message)
        self.bus.call(BUS, path, interface, method, GLib.Variant(signature, args), None,
            Gio.DBusCallFlags.NONE, 12000, None, finished)

    def manager(self, method, signature='()', args=(), done=None, failed=None):
        self.call(ROOT, 'org.unityconnect.Manager1', method, signature, args, done, failed)

    def connected(self, source, result):
        try:
            self.bus = Gio.bus_get_finish(result)
            self.bus.signal_subscribe(BUS, 'org.unityconnect.Manager1', 'Changed', ROOT, None, Gio.DBusSignalFlags.NONE, self.signal)
            self.bus.signal_subscribe('org.freedesktop.DBus', 'org.freedesktop.DBus', 'NameOwnerChanged', '/org/freedesktop/DBus', BUS, Gio.DBusSignalFlags.NONE, self.owner)
            self.request_access()
        except GLib.Error as error: self.error(error.message)

    def request_access(self):
        self.requested = True
        self.manager('RequestAccess', '(sas)', ('Unity Phone', ['read', 'control']), lambda _: self.refresh())

    def owner(self, *args):
        _, old, new = args[-1].unpack()
        self.invalidate()
        if new: self.request_access()
        else: self.error('Unity is stopped. Start Unity to reconnect your phone.')

    def invalidate(self):
        self.epoch += 1; self.devices.clear(); self.operations.clear(); self.approved = False
        self.pending = self.again = False; self.device_pending.clear(); self.device_dirty.clear(); self.changed()

    def signal(self, *args):
        path = args[-1].unpack()[0]
        if path in self.operations: self.read_operation(path)
        elif path in self.devices and self.approved: self.read_device(path)
        elif path == ROOT or '/devices/' in path: self.refresh()

    def accept_device(self, path, item):
        item['capabilities'] = {c['id']: c for c in item.get('capabilities', [])}
        cap = item['capabilities'].get('call_control', {})
        control = item.get('state', {}).get('call_control', {})
        if not item.get('connected') or cap.get('status') != 'available' or 'call_control' in item.get('disabled', []): item['state'] = {}
        signature = (bool(item.get('connected')), cap.get('status'), control.get('integration_state'), control.get('source'))
        previous = self.sessions.get(path, (None,0))
        self.sessions[path] = (signature, previous[1] + int(signature != previous[0]))
        return item

    def read_device(self, path):
        if path in self.device_pending: self.device_dirty.add(path); return
        self.device_pending.add(path); epoch = self.epoch
        def read(raw):
            if epoch != self.epoch: return
            self.device_pending.discard(path)
            if path in self.devices: self.devices[path] = self.accept_device(path,json.loads(raw)); self.changed()
            if path in self.device_dirty: self.device_dirty.discard(path); self.read_device(path)
        def failed(message):
            self.device_pending.discard(path); self.device_dirty.discard(path)
            if epoch == self.epoch: self.refresh()
        self.call(path, DEVICE, 'GetState', done=read, failed=failed)

    def refresh(self):
        if self.pending: self.again = True; return
        self.pending = True; token = self.epoch
        def status(raw):
            if token != self.epoch: return
            self.approved = bool(json.loads(raw).get('approved'))
            if not self.approved:
                self.devices.clear(); self.operations.clear(); self.finish_refresh(); return
            self.manager('ListDevices', done=listed, failed=failed)
        def failed(message):
            if token != self.epoch: return
            self.pending = False; self.again = False
            self.invalidate(); self.error(message)
        def listed(paths):
            if token != self.epoch: return
            previous = self.devices; collected = {}; remaining = set(paths)
            if not paths: self.devices = {}; self.finish_refresh(); return
            def received(path, raw):
                if token != self.epoch: return
                item = self.accept_device(path,json.loads(raw))
                collected[path] = item; remaining.discard(path)
                if not remaining:
                    self.devices = {p: collected[p] for p in paths}; self.finish_refresh()
            for path in paths: self.call(path, DEVICE, 'GetState', done=lambda raw, p=path: received(p, raw), failed=failed)
        self.manager('GetAccessStatus', done=status, failed=failed)

    def finish_refresh(self):
        self.pending = False; self.changed()
        if self.again: self.again = False; GLib.idle_add(lambda: (self.refresh(), False)[1])

    def ready(self, path):
        item = self.devices.get(path, {}); control = item.get('state', {}).get('call_control', {})
        return bool(self.approved and item.get('connected') and 'call_control' not in item.get('disabled', []) and
            item.get('capabilities', {}).get('call_control', {}).get('status') == 'available' and
            control.get('source') == 'unity_phone' and control.get('integration_state', 'connected') == 'connected')

    def execute(self, path, method, args=None, done=None, failed=None):
        self.transport(path, 'phone', {'method': method, 'args': args or {}},
            lambda result: done(result.get('result')) if done else None, failed)

    def transport(self, path, action, data=None, done=None, failed=None):
        if not self.ready(path): (failed or self.error)('Connect Unity Phone and enable its bridge in Unity.'); return
        token = self.epoch; session = self.sessions.get(path)
        def valid(): return token == self.epoch and session == self.sessions.get(path) and self.ready(path)
        def started(operation):
            if not valid(): return
            self.operations[operation] = (path, token, session, done, failed)
            self.read_operation(operation)
        def error(message):
            if valid(): (failed or self.error)(message)
        self.call(path, DEVICE, 'Execute', '(sss)', ('call_control', action, json.dumps(data or {}, ensure_ascii=False)), started, error)

    def read_operation(self, operation):
        meta = self.operations.get(operation)
        if not meta: return
        path, epoch, session, done, failed = meta
        def read(raw):
            if operation not in self.operations: return
            state = json.loads(raw)
            if state.get('status') == 'running': return
            self.operations.pop(operation, None)
            if epoch != self.epoch or session != self.sessions.get(path) or not self.ready(path): return
            if state.get('status') == 'completed':
                if done: done(state.get('result') or {})
            else: (failed or self.error)(state.get('error') or 'The phone could not complete this action.')
        def unavailable(message):
            self.operations.pop(operation, None)
            if epoch == self.epoch and session == self.sessions.get(path) and self.ready(path): (failed or self.error)(message)
        self.call(operation, 'org.unityconnect.Operation1', 'GetState', done=read, failed=unavailable)

    def enable(self, path, enabled=True):
        self.call(path, DEVICE, 'SetFeatureEnabled', '(sb)', ('call_control', enabled), lambda _: self.refresh())


class PhoneWindow(Adw.ApplicationWindow):
    def __init__(self, app):
        super().__init__(application=app, title='Unity Phone', default_width=940, default_height=760)
        self.app = app; self.path = None; self.generation = 0; self.updating = False
        self.loaded = {}; self.cursors = {}; self.items = {}; self.settings = {}; self.sims = []
        self.dialogs = []
        self.query = ''; self.search_source = None; self.event_cursor = None; self.detail = None
        self.toasts = Adw.ToastOverlay(); self.set_content(self.toasts)
        self.split = Adw.NavigationSplitView(min_sidebar_width=210, max_sidebar_width=250)
        self.toasts.set_child(self.split)
        sidebar = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        tool = Adw.ToolbarView(); tool.add_top_bar(Adw.HeaderBar(title_widget=Adw.WindowTitle(title='Unity Phone'))); tool.set_content(sidebar)
        self.phones = Gtk.DropDown(model=Gtk.StringList.new(['No phones paired']))
        self.phones.set_margin_start(12); self.phones.set_margin_end(12); self.phones.set_margin_bottom(12)
        self.phones.connect('notify::selected', self.selected); sidebar.append(self.phones)
        self.nav = Gtk.ListBox(selection_mode=Gtk.SelectionMode.SINGLE); self.nav.add_css_class('navigation-sidebar')
        self.nav.connect('row-selected', self.navigate); sidebar.append(self.nav)
        footer = text('Calls stay on your phone.', 'dim-label', wrap=True, margin_start=18, margin_end=18, margin_bottom=18, vexpand=True, valign=Gtk.Align.END)
        sidebar.append(footer); self.split.set_sidebar(Adw.NavigationPage.new(tool, 'Unity Phone'))
        self.stack = Gtk.Stack(vexpand=True); self.title = Adw.WindowTitle(title='Recents')
        self.toolbar = Adw.ToolbarView(); header = Adw.HeaderBar(title_widget=self.title)
        header.pack_end(button('Refresh', self.reload, icon='view-refresh-symbolic'))
        menu = Gio.Menu(); menu.append('About Unity Phone', 'app.about'); menu.append('Quit', 'app.quit')
        header.pack_end(Gtk.MenuButton(icon_name='open-menu-symbolic', menu_model=menu))
        self.toolbar.add_top_bar(header)
        column = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.banner = Adw.Banner(title='Connecting through Unity…', revealed=True); self.banner.set_button_label('Open Unity')
        self.banner.connect('button-clicked', lambda *_: app.open_unity()); column.append(self.banner)
        self.live = Gtk.Button(label='Show current call', visible=False, margin_start=18, margin_end=18, margin_top=12)
        self.live.add_css_class('suggested-action'); self.live.connect('clicked', lambda *_: app.show_calls(self.path)); column.append(self.live)
        column.append(self.stack); self.toolbar.set_content(column)
        self.split.set_content(Adw.NavigationPage.new(self.toolbar, 'Phone'))
        self.pages = {}
        for name, title, icon in [('recents','Recents','document-open-recent-symbolic'), ('contacts','Contacts','system-users-symbolic'),
                ('favorites','Favorites','starred-symbolic'), ('keypad','Keypad','input-dialpad-symbolic'), ('settings','Settings','emblem-system-symbolic')]:
            box = content_box(); self.stack.add_named(scrolled(box), name)
            item = Gtk.ListBoxRow(); line = Gtk.Box(spacing=12, margin_top=11, margin_bottom=11, margin_start=12, margin_end=12)
            line.append(Gtk.Image(icon_name=icon)); line.append(text(title)); item.set_child(line); item.page_name = name; item.page_title = title
            self.pages[name] = box; self.nav.append(item)
        self.build_recents(); self.build_contacts(); self.build_keypad(); self.build_settings()
        bp = Adw.Breakpoint.new(Adw.BreakpointCondition.parse('max-width: 700sp')); bp.add_setter(self.split, 'collapsed', True); self.add_breakpoint(bp)
        self.nav.select_row(self.nav.get_row_at_index(0))
        self.connect('close-request', self.close_window)

    def close_window(self, *_):
        if self.app.preferences.get('background',True): self.set_visible(False); return True
        if not self.app.call_windows: self.app.quit()
        return False

    def close_dialogs(self):
        for dialog in list(self.dialogs):
            dialog.set_sensitive(False); dialog.close()
        self.dialogs.clear()

    def error(self, message):
        self.toasts.add_toast(Adw.Toast(title=str(message)[:300], timeout=7))

    def compose_message(self, number):
        helper = Path(__file__).resolve().parents[2]/'libexec/unity/unityctl'
        if not helper.is_file():
            self.rpc('composeSms', {'number':number}); return
        device = self.path.rsplit('d_',1)[-1] if self.path else ''
        try:
            Gio.Subprocess.new([str(helper),'launch-messages','--device='+device,'--recipient='+number],Gio.SubprocessFlags.NONE)
        except GLib.Error as error:
            self.app.error(error.message)

    def rpc(self, method, args=None, done=None, failed=None):
        path, generation = self.path, self.generation
        def accept(value):
            if path == self.path and generation == self.generation:
                if done: done(value)
        def reject(message):
            if path == self.path and generation == self.generation: (failed or self.error)(message)
        self.app.bridge.execute(path, method, args, accept, reject)

    def selected(self, dropdown, _):
        if self.updating: return
        paths = list(self.app.bridge.devices); index = dropdown.get_selected()
        self.choose(paths[index] if index < len(paths) else None)

    def choose(self, path):
        if self.path != path:
            self.close_dialogs(); self.path = path; self.generation += 1; self.loaded.clear(); self.settings = {}; self.sims = []; self.detail = None
            self.event_cursor = None; self.query = ''; self.search.set_text(''); self.number.set_text(''); self.reset_lists()
        self.update()

    def reset_lists(self):
        self.cursors.clear(); self.items.clear()
        for name, box in [('recents', self.recents), ('contacts', self.contacts), ('favorites', self.favorites)]:
            clear(box); self.empty_labels[name].set_visible(True); self.more[name].set_visible(False)
        clear(self.settings_remote)

    def update(self):
        bridge = self.app.bridge; paths = list(bridge.devices)
        if self.path not in paths:
            self.close_dialogs(); self.path = paths[0] if paths else None; self.generation += 1; self.loaded.clear(); self.settings = {}; self.sims = []; self.reset_lists()
        self.updating = True
        self.phones.set_model(Gtk.StringList.new([bridge.devices[p].get('name','Phone') for p in paths] or ['No phones paired']))
        if self.path in paths: self.phones.set_selected(paths.index(self.path))
        self.updating = False
        item = bridge.devices.get(self.path, {}); state = item.get('state', {}).get('call_control', {})
        ready = bridge.ready(self.path)
        if not ready:
            self.close_dialogs()
            self.generation += 1; self.loaded.clear(); self.settings = {}; self.sims = []; self.detail = None; self.reset_lists()
            self.banner.set_title('Connect a phone in Unity.' if not paths else state.get('error') or item.get('capabilities',{}).get('call_control',{}).get('reason') or 'Enable the Unity Phone bridge and companion access on your phone.')
        elif state.get('phone_state',{}).get('apiVersion',1) < 2:
            self.banner.set_title('Update Unity Phone on Android for all mirroring features.')
        self.banner.set_revealed(not ready or state.get('phone_state',{}).get('apiVersion',1) < 2)
        self.live.set_visible(ready and bool(state.get('calls')))
        self.title.set_subtitle(item.get('name', ''))
        self.updating = True
        cap = item.get('capabilities',{}).get('call_control',{})
        self.enable_bridge.set_active(cap.get('status') in ('available','user_action_required'))
        self.enable_bridge.set_sensitive(bool(self.path and item.get('connected') and bridge.approved and cap.get('status') in ('available','disabled','user_action_required')))
        self.updating = False
        self.pages['keypad'].set_sensitive(ready)
        event = state.get('phone_event', {}); cursor = (event.get('sequence'), event.get('timestamp'), event.get('event'))
        if cursor != self.event_cursor:
            self.event_cursor = cursor
            kind = event.get('event','')
            if kind.startswith('CONTACT_') or state.get('resynchronized'):
                for name in ('contacts','favorites'): self.loaded.pop(name, None)
            if kind == 'CALL_LOG_UPDATED' or kind in ('CALL_REMOVED','CALL_DISCONNECTED'): self.loaded.pop('recents', None)
            if kind == 'PHONE_SETTINGS_CHANGED': self.loaded.pop('settings', None)
        if ready: self.load_visible()

    def navigate(self, box, item):
        if not item: return
        self.stack.set_visible_child_name(item.page_name); self.title.set_title(item.page_title); self.split.set_show_content(True)
        self.load_visible()

    def load_visible(self):
        if not hasattr(self, 'recents') or not self.app.bridge.ready(self.path): return
        name = self.stack.get_visible_child_name()
        if name in ('recents','contacts','favorites') and name not in self.loaded: self.load_list(name)
        if name in ('settings','keypad') and 'settings' not in self.loaded: self.load_settings()

    def reload(self):
        self.loaded.clear(); self.app.bridge.refresh(); self.load_visible()

    def build_recents(self):
        box = self.pages['recents']; heading = Gtk.Box(spacing=12); heading.append(text('Recent calls', 'title-1', hexpand=True))
        self.missed = Gtk.ToggleButton(label='Missed'); self.missed.connect('toggled', lambda *_: (self.loaded.pop('recents', None), self.load_list('recents'))); heading.append(self.missed)
        heading.append(button('Clear call history', lambda: self.confirm('Clear all call history?', 'This deletes call history on your phone.', lambda: self.rpc('clearRecentCalls', {'confirmed':True}, lambda _: self.reload())), icon='user-trash-symbolic'))
        box.append(heading); self.recents = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE); self.recents.add_css_class('boxed-list'); box.append(self.recents)
        self.empty_labels = {'recents': text('Your phone’s call history will appear here.', 'dim-label', wrap=True)}; box.append(self.empty_labels['recents'])
        self.more = {'recents': button('Load more', lambda: self.load_list('recents', True))}; self.more['recents'].set_visible(False); box.append(self.more['recents'])

    def build_contacts(self):
        box = self.pages['contacts']; heading = Gtk.Box(spacing=12); heading.append(text('Contacts', 'title-1', hexpand=True))
        heading.append(button('New contact', lambda: self.edit_contact(), icon='list-add-symbolic')); box.append(heading)
        self.search = Gtk.SearchEntry(placeholder_text='Search names or phone numbers'); self.search.connect('search-changed', self.searched); box.append(self.search)
        for name, title in [('contacts',None),('favorites','Favorites')]:
            target = self.pages[name]
            if title: target.append(text(title, 'title-1'))
            items = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE); items.add_css_class('boxed-list'); setattr(self, name, items); target.append(items)
            self.empty_labels[name] = text('No contacts to show.' if name == 'contacts' else 'Star a contact to keep it here.', 'dim-label', wrap=True); target.append(self.empty_labels[name])
            self.more[name] = button('Load more', lambda n=name: self.load_list(n, True)); self.more[name].set_visible(False); target.append(self.more[name])

    def searched(self, *_):
        if self.search_source: GLib.source_remove(self.search_source)
        def search():
            self.search_source = None; self.query = self.search.get_text(); self.loaded.pop('contacts', None)
            if self.app.bridge.ready(self.path): self.load_list('contacts')
            return False
        self.search_source = GLib.timeout_add(250, search)

    def load_list(self, name, more=False):
        if not self.app.bridge.ready(self.path): return
        query = self.query; missed = self.missed.get_active(); offset = self.cursors.get(name) if more else 0
        if more and offset is None: return
        token = object(); self.loaded[name] = token
        args = {'offset':offset or 0, 'limit':50}
        method = {'recents':'getRecentCalls','favorites':'getFavoriteContacts','contacts':'searchContacts' if query else 'getContacts'}[name]
        if name == 'recents': args['missed'] = missed
        if name == 'contacts' and query: args['query'] = query
        def loaded(page):
            if self.loaded.get(name) is not token: return
            page = page or {}; items = page.get('items', []); box = getattr(self, name)
            if not more: clear(box); self.items[name] = []
            known = {item.get('id') for item in self.items.get(name, [])}
            for item in items:
                if item.get('id') in known: continue
                known.add(item.get('id')); self.items.setdefault(name, []).append(item)
                if name == 'recents': self.recent_row(box, item)
                else: self.contact_row(box, item)
            self.cursors[name] = page.get('nextOffset'); self.more[name].set_visible(page.get('nextOffset') is not None)
            self.empty_labels[name].set_label('No recent calls.' if name == 'recents' else 'No contacts found.' if name == 'contacts' else 'No favorite contacts.')
            self.empty_labels[name].set_visible(not self.items.get(name))
        def failed(message):
            if self.loaded.get(name) is token:
                self.empty_labels[name].set_label(message); self.empty_labels[name].set_visible(True); self.error(message)
        self.rpc(method, args, loaded, failed)

    def contact_row(self, box, item):
        r = row(item.get('name') or item.get('number') or 'Unnamed contact', item.get('number',''), lambda: self.open_contact(item['id']))
        avatar = Adw.Avatar(size=36, text=item.get('name',''), show_initials=True); r.add_prefix(avatar)
        box.append(r)
        if item.get('starred'): r.add_suffix(Gtk.Image(icon_name='starred-symbolic'))

    def recent_row(self, box, item):
        stamp = dt.datetime.fromtimestamp(item.get('timestamp', 0)/1000).strftime('%a, %d %b · %H:%M')
        kind = {1:'Incoming',2:'Outgoing',3:'Missed',4:'Voicemail',5:'Rejected',6:'Blocked',7:'Answered elsewhere'}.get(item.get('type'),'Call')
        title = item.get('name') or item.get('number') or 'Private number'
        r = row(title, f'{kind} · {stamp} · {duration(item.get("duration",0))}', lambda: self.recent_details(item))
        r.add_prefix(Gtk.Image(icon_name='call-missed-symbolic' if item.get('type') == 3 else 'call-outgoing-symbolic' if item.get('type') == 2 else 'call-incoming-symbolic'))
        if item.get('number'): r.add_suffix(button('Call', lambda: self.dial(item['number']), icon='call-start-symbolic'))
        box.append(r)

    def recent_details(self, item):
        box = content_box(); box.append(row(item.get('name') or item.get('number') or 'Private number', item.get('number','')))
        details = group('Call record'); box.append(details)
        details.add(row('Time',dt.datetime.fromtimestamp(item.get('timestamp',0)/1000).strftime('%c')))
        details.add(row('Duration',duration(item.get('duration',0))))
        details.add(row('Type',{1:'Incoming',2:'Outgoing',3:'Missed',4:'Voicemail',5:'Rejected',6:'Blocked',7:'Answered elsewhere'}.get(item.get('type'),'Call')))
        if item.get('simId'): details.add(row('Calling account',item['simId']))
        if item.get('number'):
            box.append(button('Call', lambda: self.dial(item['number']), 'suggested-action'))
            box.append(button('Create contact', lambda: self.edit_contact(number=item['number'])))
            box.append(button('Message', lambda: self.compose_message(item['number'])))
        box.append(button('Delete call record', lambda: self.confirm('Delete call record?', 'The record will be deleted on your phone.', lambda: self.rpc('deleteRecentCall', {'recentId':item['id']}, lambda _: self.reload())), 'destructive-action'))
        self.dialog('Call details', box)

    def build_keypad(self):
        box = self.pages['keypad']; box.append(text('Dial a number', 'title-1'))
        self.number = Gtk.Entry(placeholder_text='Phone number', input_purpose=Gtk.InputPurpose.PHONE, max_length=64)
        self.number.add_css_class('phone-number'); self.number.connect('activate', lambda *_: self.dial()); box.append(self.number)
        self.sim_picker = Adw.ComboRow(title='Calling SIM', model=Gtk.StringList.new(['Android default / ask each time']))
        sims = group('Calling account'); sims.add(self.sim_picker); box.append(sims)
        box.append(keypad(lambda digit: self.number.set_text(self.number.get_text() + digit), speed=self.speed_dial))
        actions = Gtk.Box(spacing=12, halign=Gtk.Align.CENTER)
        actions.append(button('Backspace', lambda: self.number.set_text(self.number.get_text()[:-1]), icon='edit-clear-symbolic'))
        call = button('Call', self.dial, 'suggested-action'); call.add_css_class('pill'); actions.append(call)
        actions.append(button('Save number', lambda: self.edit_contact(number=self.number.get_text()), icon='contact-new-symbolic')); box.append(actions)
        box.append(text('Hold 0 for +. Hold 2–9 for speed dial. Calls are placed on your Android phone.', 'dim-label', wrap=True))

    def dial(self, number=None):
        value = self.number.get_text().strip() if number is None else number
        if not value: return
        args = {'number':value}; index = self.sim_picker.get_selected()
        if index and index <= len(self.sims): args['simId'] = self.sims[index-1]['id']
        self.rpc('placeCall', args, lambda _: self.toasts.add_toast(Adw.Toast(title='Call requested on phone.')))

    def speed_dial(self, key):
        number = self.settings.get('speedDials', {}).get(key)
        if number: self.dial(number)
        else: self.error('Set this speed dial in Settings.')

    def dialog(self, title, child):
        dialog = Adw.Dialog(title=title, content_width=600, content_height=620)
        toolbar = Adw.ToolbarView(); toolbar.add_top_bar(Adw.HeaderBar(title_widget=Adw.WindowTitle(title=title))); toolbar.set_content(scrolled(child))
        dialog.set_child(toolbar); self.dialogs.append(dialog)
        dialog.connect('closed',lambda widget:self.dialogs.remove(widget) if widget in self.dialogs else None)
        dialog.present(self); return dialog

    def confirm(self, heading, body, action):
        path, generation = self.path, self.generation
        dialog = Adw.AlertDialog(heading=heading, body=body); dialog.add_response('cancel','Cancel'); dialog.add_response('confirm','Delete')
        dialog.set_response_appearance('confirm', Adw.ResponseAppearance.DESTRUCTIVE); dialog.set_close_response('cancel')
        dialog.connect('response', lambda _, answer: action() if answer == 'confirm' and (path,generation) == (self.path,self.generation) else None); dialog.present(self)

    def open_contact(self, contact_id):
        def loaded(contact):
            if not contact: self.error('Contact no longer exists.'); return
            box = content_box(); top = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, halign=Gtk.Align.CENTER)
            avatar = Adw.Avatar(size=88, text=contact.get('name',''), show_initials=True); top.append(avatar)
            top.append(text(contact.get('name') or 'Unnamed contact', 'title-1', wrap=True)); box.append(top)
            def show_photo(result):
                if result and result.get('photo'):
                    try:
                        loader = GdkPixbuf.PixbufLoader.new_with_type('jpeg'); loader.write(base64.b64decode(result['photo'])); loader.close()
                        avatar.set_custom_image(Gdk.Texture.new_for_pixbuf(loader.get_pixbuf()))
                    except (GLib.Error, ValueError): pass
            self.rpc('getContactPhoto', {'contactId':contact_id}, show_photo, lambda _: None)
            actions = Gtk.Box(spacing=16, halign=Gtk.Align.CENTER, homogeneous=True)
            accounts = contact.get('accounts', [])
            phones = self.contact_numbers(contact)
            def quick(label, icon, callback, enabled=True, tooltip=None):
                column = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8, halign=Gtk.Align.CENTER)
                control = button(tooltip or label, callback, icon=icon); control.add_css_class('contact-action')
                control.set_sensitive(enabled); control.update_property([Gtk.AccessibleProperty.LABEL],[tooltip or label])
                column.append(control); column.append(text(label, 'caption', xalign=.5)); actions.append(column)
                return control
            quick('Call','call-start-symbolic',lambda:self.contact_number_action(contact,'call'),bool(phones))
            quick('Message','mail-message-new-symbolic',lambda:self.contact_number_action(contact,'message'),bool(phones),tooltip='Message')
            def favorite():
                desired=not contact.get('starred',False); star.set_sensitive(False)
                def saved(_):
                    contact['starred']=desired; star.set_icon_name('starred-symbolic' if desired else 'non-starred-symbolic')
                    star.set_tooltip_text('Remove from favorites' if desired else 'Add to favorites')
                    star.update_property([Gtk.AccessibleProperty.LABEL],[star.get_tooltip_text()])
                    if desired: star.add_css_class('suggested-action')
                    else: star.remove_css_class('suggested-action')
                    star.set_sensitive(True); self.reload()
                def failed(message): star.set_sensitive(True); self.error(message)
                self.rpc('setContactFavorite',{'contactId':contact_id,'starred':desired},saved,failed)
            star=quick('Favorite','starred-symbolic' if contact.get('starred') else 'non-starred-symbolic',favorite,tooltip='Remove from favorites' if contact.get('starred') else 'Add to favorites')
            if contact.get('starred'): star.add_css_class('suggested-action')
            writable=any(a.get('writable') for a in accounts)
            unknown=any(not a.get('writableKnown',True) for a in accounts)
            def edit():
                dialog.close()
                if writable: self.edit_contact(contact_id=contact_id)
                else: self.rpc('editContactOnPhone',{'contactId':contact_id})
            quick('Edit','document-edit-symbolic',edit,(writable or unknown) and self.settings.get('permissions',{}).get('editContacts',True),tooltip='Edit' if writable else 'Edit on phone')
            box.append(actions)
            info = group('Contact details'); box.append(info)
            fields = list(contact.get('fields', []))
            if phones and not any(f.get('mime')==PHONE_MIME for f in fields): fields.extend(dict(value=n,label=label,mime=PHONE_MIME) for n,label in phones)
            for field in fields:
                value = field.get('value',''); mime = field.get('mime'); caption = next((name for name,m in FIELD_TYPES if m==mime), 'Details')
                r = row(value, ' · '.join(filter(None,[caption,field.get('label'),field.get('extra')])))
                if mime == PHONE_MIME:
                    r.add_suffix(button('Call', lambda n=value: self.dial(n), icon='call-start-symbolic'))
                    r.add_suffix(button('Message', lambda n=value: self.compose_message(n), icon='mail-message-new-symbolic'))
                elif mime == 'vnd.android.cursor.item/email_v2': r.add_suffix(button('Email', lambda v=value: self.open_uri('mailto:'+GLib.uri_escape_string(v,'@',False)), icon='mail-send-symbolic'))
                elif mime == 'vnd.android.cursor.item/website':
                    r.add_suffix(button('Open website', lambda v=value: self.open_uri(v if '://' in v else 'https://'+v), icon='web-browser-symbolic'))
                elif mime == 'vnd.android.cursor.item/postal-address_v2': r.add_suffix(button('Open map', lambda v=value: self.open_uri('geo:0,0?q='+GLib.uri_escape_string(v,None,False)), icon='mark-location-symbolic'))
                info.add(r)
            manage = group('Manage contact'); box.append(manage)
            manage.add(row('Groups', ', '.join(contact.get('groups', [])) or 'Choose group membership', lambda: self.contact_groups(contact)))
            manage.add(row('Link another contact', 'Combine contact entries on your phone', lambda: self.link_contact(contact)))
            accounts = contact.get('accounts', [])
            for account in accounts:
                manage.add(row(account.get('account') or 'Device contact', 'Edit on phone' if not account.get('writableKnown',True) else 'Editable account' if account.get('writable') else 'Read-only account'))
                if len(accounts)>1 and account.get('writable'):
                    manage.add(row('Separate '+(account.get('account') or 'device source'), 'Unlink this contact source', lambda a=account: self.separate_contact(contact,a)))
            manage.add(row('Export vCard', 'Save a shareable contact file', lambda: self.export_contact(contact)))
            manage.add(row('Edit on phone', 'Open the account’s Android contact editor', lambda: self.rpc('editContactOnPhone', {'contactId':contact_id})))
            delete = button('Delete contact', lambda: self.confirm('Delete this contact?', 'This also deletes it from its synchronized account. Read-only contacts cannot be deleted here.', lambda: self.rpc('deleteContact', {'contactId':contact_id}, lambda _: (dialog.close(), self.reload()))), 'destructive-action')
            delete.set_sensitive(bool(accounts) and all(a.get('writable') for a in accounts)); box.append(delete)
            dialog = self.dialog('Contact',box)
        self.rpc('getContact', {'contactId':contact_id}, loaded)

    @staticmethod
    def contact_numbers(contact):
        numbers = []
        for field in contact.get('fields', []):
            value=field.get('value','')
            if field.get('mime')==PHONE_MIME and value and all(n!=value for n,_ in numbers): numbers.append((value,field.get('label') or 'Phone'))
        if contact.get('number') and all(n!=contact['number'] for n,_ in numbers): numbers.append((contact['number'],'Phone'))
        return numbers

    def contact_number_action(self, contact, action):
        numbers=self.contact_numbers(contact)
        def use(number):
            if action=='call': self.dial(number)
            else: self.compose_message(number)
        if len(numbers)==1: use(numbers[0][0])
        elif numbers:
            box=content_box(); choices=group('Choose a number'); box.append(choices)
            for number,label in numbers: choices.add(row(number,label,lambda n=number:(dialog.close(),use(n))))
            dialog=self.dialog('Call' if action=='call' else 'Message',box)

    def open_uri(self, uri):
        scheme = uri.split(':',1)[0].lower()
        if scheme not in ('http','https','mailto','geo'): self.error('Unsupported address.'); return
        Gtk.UriLauncher.new(uri).launch(self, None, lambda launcher,result: self.uri_finished(launcher,result))

    def uri_finished(self, launcher, result):
        try: launcher.launch_finish(result)
        except GLib.Error as error: self.error(error.message)

    def export_contact(self, contact):
        def loaded(result):
            data = base64.b64decode(result.get('vcard',''))
            picker = Gtk.FileDialog(title='Save contact', initial_name='contact.vcf')
            def chosen(dialog, response):
                try: file = dialog.save_finish(response); file.replace_contents(data,None,False,Gio.FileCreateFlags.PRIVATE,None)
                except GLib.Error as error:
                    if not error.matches(Gtk.dialog_error_quark(), Gtk.DialogError.DISMISSED): self.error(error.message)
            picker.save(self,None,chosen)
        self.rpc('exportContact', {'contactId':contact['id']}, loaded)

    def edit_contact(self, contact_id=None, number=''):
        if contact_id:
            self.rpc('getContactDraft', {'contactId':contact_id}, lambda draft: self.contact_editor(draft,contact_id),
                lambda error: self.account_editor(contact_id,error)); return
        self.contact_editor({'fields':[{'mime':PHONE_MIME,'value':number,'label':'Mobile','type':0}]})

    def account_editor(self, contact_id, reason):
        dialog = Adw.AlertDialog(heading='Edit this account on your phone', body=reason)
        dialog.add_response('cancel','Cancel'); dialog.add_response('open','Open Phone Editor')
        path, generation = self.path, self.generation
        dialog.connect('response', lambda _,answer: self.rpc('editContactOnPhone',{'contactId':contact_id}) if answer=='open' and (path,generation)==(self.path,self.generation) else None)
        dialog.present(self)

    def contact_editor(self, draft, contact_id=None):
        box = content_box(); scope = (self.path,self.generation)
        box.append(text('Stored on your phone. Account-backed contacts use the Android account editor.', 'dim-label', wrap=True))
        names = group('Name'); box.append(names); entries = {}
        for key,title in [('first','First name'),('middle','Middle name'),('last','Last name'),('display','Display name')]:
            entry = Adw.EntryRow(title=title); entry.set_text(draft.get(key,'')); entry.set_max_length(256); entries[key] = entry; names.add(entry)
        photo_data = {'photoMode':'keep'}
        photo_label = text('Photo saved on phone' if draft.get('hasPhoto') else 'No contact photo', 'dim-label')
        photo_controls = Gtk.Box(spacing=12); photo_controls.append(photo_label)
        def picked_photo():
            picker = Gtk.FileDialog(title='Choose contact photo')
            def chosen(picker, result):
                try:
                    file = picker.open_finish(result); path = file.get_path()
                    if path is None: raise ValueError('Choose a local image.')
                    image = GdkPixbuf.Pixbuf.new_from_file_at_scale(path,320,320,True)
                    ok, data = image.save_to_bufferv('jpeg',['quality'],['80'])
                    if not ok or len(data)>96*1024: raise ValueError('Choose a smaller image.')
                    photo_data.update(photoMode='replace',photo=base64.b64encode(data).decode()); photo_label.set_label('New photo selected')
                except GLib.Error as error:
                    if not error.matches(Gtk.dialog_error_quark(), Gtk.DialogError.DISMISSED): self.error(error.message)
                except ValueError as error: self.error(str(error))
            picker.open(self,None,chosen)
        photo_controls.append(button('Choose photo', picked_photo)); photo_controls.append(button('Remove', lambda: (photo_data.clear(),photo_data.update(photoMode='remove'),photo_label.set_label('Photo removed')))); box.append(photo_controls)
        fields_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12); box.append(fields_box); fields = []
        def add_field(item):
            if len(fields)>=50: self.error('A contact can have at most 50 fields.'); return
            f = dict(item); section = group(next((n for n,m in FIELD_TYPES if m==f.get('mime')), 'Details'))
            if f.get('mime') == 'vnd.android.cursor.item/note':
                value = Gtk.TextView(wrap_mode=Gtk.WrapMode.WORD_CHAR,top_margin=12,bottom_margin=12,left_margin=12,right_margin=12); value.get_buffer().set_text(f.get('value',''))
                scroll = Gtk.ScrolledWindow(min_content_height=140,max_content_height=220,propagate_natural_height=True); scroll.set_child(value); section.add(scroll)
            else:
                value = Adw.EntryRow(title='Value'); value.set_text(f.get('value','')); section.add(value)
            label = Adw.EntryRow(title='Label'); label.set_text(f.get('label','')); section.add(label)
            extra = Adw.EntryRow(title='Job title / additional details'); extra.set_text(f.get('extra',''))
            if f.get('mime') == 'vnd.android.cursor.item/organization': section.add(extra)
            remove = button('Remove field', lambda: (fields.remove((f,section,value,label,extra)),fields_box.remove(section)), 'flat'); section.add(remove)
            fields.append((f,section,value,label,extra)); fields_box.append(section)
        for field in draft.get('fields',[]): add_field(field)
        additions = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=False, max_children_per_line=4)
        for name,mime in FIELD_TYPES: additions.insert(button('+ '+name, lambda m=mime: add_field({'mime':m,'value':'','type':0})), -1)
        box.append(additions)
        def save():
            if scope != (self.path,self.generation): self.error('The selected phone changed.'); return
            payload = {key: entry.get_text() for key,entry in entries.items()}; payload.update(photo_data)
            payload['fields'] = [dict(f, value=value.get_buffer().get_text(value.get_buffer().get_start_iter(),value.get_buffer().get_end_iter(),False) if isinstance(value,Gtk.TextView) else value.get_text(), label=label.get_text(), extra=extra.get_text(),type=0 if label.get_text()!=f.get('label','') else f.get('type',0)) for f,_,value,label,extra in fields]
            if contact_id: payload['contactId'] = contact_id
            save_button.set_sensitive(False)
            def failed(message): save_button.set_sensitive(True); self.error(message)
            self.rpc('saveContact', payload, lambda result: (dialog.close(),self.reload(),self.open_contact(result['contactId'])),failed)
        save_button = button('Save contact', save, 'suggested-action'); box.append(save_button)
        dialog = self.dialog('Edit contact' if contact_id else 'New contact',box)

    def contact_groups(self, contact):
        sources = [a for a in contact.get('accounts',[]) if a.get('writable')]
        if not sources: self.error('All contact sources are read-only.'); return
        box = content_box(); picker = Adw.ComboRow(title='Contact account',model=Gtk.StringList.new([a.get('account') or 'Device contact' for a in sources])); selection = group('Account'); selection.add(picker); box.append(selection)
        groups_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12); box.append(groups_box)
        def reload(*_):
            source = sources[picker.get_selected()]; args = {'contactId':contact['id'],'rawId':source['rawId']}; clear(groups_box)
            def loaded(groups):
                if source is not sources[picker.get_selected()]: return
                section = group('Groups'); groups_box.append(section)
                for item in groups or []:
                    switch = Adw.SwitchRow(title=item['title']); switch.set_use_markup(False); switch.set_active(item['member']); switch.set_sensitive(not item['readOnly'])
                    switch.connect('notify::active', lambda widget, _, g=item: self.rpc('setContactGroup', dict(args,groupId=g['id'],enabled=widget.get_active()),lambda _: self.reload()))
                    section.add(switch)
                if source.get('type') is None:
                    entry = Adw.EntryRow(title='New device group'); section.add(entry)
                    section.add(button('Create and add',lambda: self.rpc('createContactGroup',dict(args,title=entry.get_text()),lambda _: (reload(),self.reload()))))
            self.rpc('getContactGroups',args,loaded)
        picker.connect('notify::selected',reload); self.dialog('Contact groups',box); reload()

    def link_contact(self, contact):
        source = next((a for a in contact.get('accounts',[]) if a.get('writable')),None)
        if not source: self.error('This contact is read-only.'); return
        box = content_box(); search = Gtk.SearchEntry(placeholder_text='Find another contact'); box.append(search)
        results = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE); results.add_css_class('boxed-list'); box.append(results)
        def searched(*_):
            query = search.get_text()
            def loaded(page):
                if search.get_text()!=query: return
                clear(results)
                for target in page.get('items',[]):
                    if target['id'] != contact['id']: results.append(row(target.get('name') or target.get('number'),action=lambda t=target: link(t)))
            self.rpc('searchContacts' if query else 'getContacts',dict(limit=50,**({'query':query} if query else {})),loaded)
        def link(target):
            def detail(other):
                raw = next((a for a in other.get('accounts',[]) if a.get('writable')),None)
                if not raw: self.error('The selected contact is read-only.'); return
                self.rpc('linkContacts',{'contactId':contact['id'],'rawId':source['rawId'],'otherContactId':other['id'],'otherRawId':raw['rawId'],'together':True},lambda _: (dialog.close(),self.reload()))
            self.rpc('getContact',{'contactId':target['id']},detail)
        search.connect('search-changed',searched); dialog = self.dialog('Link contact',box); searched()

    def separate_contact(self, contact, source):
        others = [a for a in contact['accounts'] if a['rawId'] != source['rawId']]
        def step(index=0):
            if index>=len(others): self.reload(); return
            other = others[index]
            self.rpc('linkContacts',{'contactId':contact['id'],'rawId':source['rawId'],'otherContactId':contact['id'],'otherRawId':other['rawId'],'together':False},lambda _: step(index+1))
        step()

    def build_settings(self):
        box = self.pages['settings']; box.append(text('Settings', 'title-1'))
        connection = group('Phone connection', 'Unity handles pairing and transport for Unity Phone.'); box.append(connection)
        self.enable_bridge = Adw.SwitchRow(title='Unity Phone bridge',subtitle='Relay calls and phone data through Unity.')
        self.enable_bridge.connect('notify::active',lambda row,_: self.app.bridge.enable(self.path,row.get_active()) if not self.updating else None); connection.add(self.enable_bridge)
        connection.add(button('Open Unity',self.app.open_unity)); connection.add(button('Open Unity Phone on Android',lambda: self.rpc('openPhoneSettings')))
        appearance = group('Linux appearance'); box.append(appearance)
        theme = Adw.ComboRow(title='Appearance',model=Gtk.StringList.new(['System','Light','Dark']))
        theme.set_selected(['system','light','dark'].index(self.app.preferences.get('theme','system')))
        theme.connect('notify::selected',lambda row,_: self.app.set_preference('theme',['system','light','dark'][row.get_selected()])); appearance.add(theme)
        background = Adw.SwitchRow(title='Run in background',subtitle='Show calls and notifications while this window is closed.'); background.set_active(self.app.preferences.get('background',True))
        background.connect('notify::active',lambda row,_: self.app.set_preference('background',row.get_active())); appearance.add(background)
        self.settings_remote = Gtk.Box(orientation=Gtk.Orientation.VERTICAL,spacing=24); box.append(self.settings_remote)
        privacy = group('About'); box.append(privacy)
        privacy.add(row('Unity Phone for Linux', 'Calls and contacts stay managed by your Android phone.'))
        privacy.add(row('Phone permissions and call alerts', 'Default Phone role, Android permissions, emergency calling and lock-screen alerts are managed on the phone.'))

    def load_settings(self):
        self.loaded['settings'] = True
        def loaded(settings):
            self.settings = settings or {}; self.render_settings()
        self.rpc('getPhoneSettings',done=loaded)
        def sims(accounts):
            self.sims = [a for a in accounts or [] if a.get('enabled',True)]
            self.sim_picker.set_model(Gtk.StringList.new(['Android default / ask each time']+[a.get('label') or a['id'] for a in self.sims]))
            if self.settings: self.render_settings()
        self.rpc('getSimAccounts',done=sims)

    def render_settings(self):
        clear(self.settings_remote); settings = self.settings
        appearance = group('Android appearance'); self.settings_remote.append(appearance)
        theme = Adw.ComboRow(title='Phone theme',model=Gtk.StringList.new(['System','Light','Dark'])); theme.set_selected(['system','light','dark'].index(settings.get('theme','system')))
        theme.connect('notify::selected',lambda row,_: self.rpc('setPhoneSettings',{'theme':['system','light','dark'][row.get_selected()]},lambda _:self.reload())); appearance.add(theme)
        for key,title in [('dynamic','Use system accent on Android'),('showNumbers','Show caller numbers')]:
            switch = Adw.SwitchRow(title=title); switch.set_active(settings.get(key,True)); switch.connect('notify::active',lambda row,_,k=key:self.rpc('setPhoneSettings',{k:row.get_active()},lambda _:self.reload())); appearance.add(switch)
        calling = group('Calling'); self.settings_remote.append(calling)
        calling.add(row('Default Phone app', 'Unity Phone' if settings.get('defaultPhone') else 'Choose Unity Phone in Android settings'))
        accounts = ['']+[a['id'] for a in self.sims]; picker = Adw.ComboRow(title='Default calling SIM',model=Gtk.StringList.new(['Android default / ask each time']+[a.get('label') or a['id'] for a in self.sims]))
        picker.set_selected(accounts.index(settings.get('defaultSim','')) if settings.get('defaultSim','') in accounts else 0)
        picker.connect('notify::selected',lambda row,_:self.rpc('setPhoneSettings',{'defaultSim':accounts[row.get_selected()]},lambda _:self.reload())); calling.add(picker)
        permissions = settings.get('permissions',{})
        for key,title in [('contacts','Read contacts'),('editContacts','Edit contacts'),('history','Read call history'),('editHistory','Edit call history')]: calling.add(row(title,'Allowed on phone' if permissions.get(key) else 'Allow in Unity Phone on Android'))
        speed = group('Speed dial', 'Hold 2–9 on the keypad to call. These numbers are shared with Android Unity Phone.'); self.settings_remote.append(speed)
        for key in '23456789':
            entry = Adw.EntryRow(title=key); entry.set_text(settings.get('speedDials',{}).get(key,'')); entry.set_max_length(64)
            entry.add_suffix(button('Save speed dial',lambda k=key,e=entry:self.rpc('setPhoneSettings',{'speedDials':{k:e.get_text() or None}},lambda _:self.reload()),icon='emblem-ok-symbolic')); speed.add(entry)


class CallWindow(Adw.ApplicationWindow):
    """Complete remote Telecom controls, with primary actions outside scrolling content."""
    def __init__(self, app, path):
        super().__init__(application=app, title='Unity Phone · Call', default_width=470, default_height=720)
        self.app, self.path = app, path; self.selected = None; self.signature = None; self.sims = []; self.keypad_open = False
        self.tone_call = None; self.tone_source = None; self.elapsed_label = None; self.current = {}; self.last_call = {}; self.audio_dialog = None; self.photo_key = None; self.photo_data = None
        self.audio_options = {'output':[''],'microphone':['']}; self.audio_selection = {'output':'','microphone':''}
        self.toasts = Adw.ToastOverlay(); self.set_content(self.toasts)
        toolbar = Adw.ToolbarView(); self.toasts.set_child(toolbar)
        header = Adw.HeaderBar(title_widget=Adw.WindowTitle(title='Unity Phone')); header.pack_end(button('Open Phone',lambda:app.show_phone(path),icon='view-grid-symbolic')); toolbar.add_top_bar(header)
        column = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        self.status = Adw.Banner(title='',revealed=False); column.append(self.status)
        self.body = content_box(); column.append(scrolled(self.body,560))
        self.primary = Gtk.Box(spacing=12,homogeneous=True,margin_start=24,margin_end=24,margin_top=12,margin_bottom=24); column.append(self.primary)
        toolbar.set_content(column)
        self.clock_source = GLib.timeout_add_seconds(1,self.tick)
        self.connect('close-request',self.closed)
        self.update()
        self.rpc('getSimAccounts',done=self.got_sims)

    def closed(self, *_):
        self.stop_tone()
        if self.clock_source: GLib.source_remove(self.clock_source); self.clock_source = None
        self.app.call_windows.pop(self.path,None); return False

    def got_sims(self, accounts):
        self.sims = accounts or []; self.signature = None; self.update()

    def rpc(self, method, args=None, done=None, failed=None):
        self.app.bridge.execute(self.path, method, args, done, failed or self.error)

    def error(self, message):
        self.toasts.add_toast(Adw.Toast(title=str(message)[:300],timeout=7))

    def action(self, method, call=None, extra=None):
        call = call or self.current
        args = {'callId':call['id']} if call.get('id') else {}
        args.update(extra or {}); self.rpc(method,args)

    def update(self):
        item = self.app.bridge.devices.get(self.path,{}); control = item.get('state',{}).get('call_control',{})
        state = control.get('phone_state',{}); ready = self.app.bridge.ready(self.path)
        self.status.set_title(control.get('error') or state.get('error') or 'Phone disconnected. Reconnect through Unity.')
        self.status.set_revealed(not ready or bool(control.get('error') or state.get('error')))
        if not ready:
            self.last_call = {}; self.sims = []; self.selected = None; self.photo_key = None; self.photo_data = None
        self.state = state if ready else {}; self.audio = item.get('state',{}).get('call_audio',{}) if ready else {}
        calls = [c for c in self.state.get('calls',[]) if c.get('state') != 7]
        top = [c for c in calls if not c.get('parentId')]
        ringing = next((c for c in top if c.get('canAnswer')),None)
        current = next((c for c in top if c.get('id') == self.selected),None)
        if ringing and (not current or not current.get('canAnswer')): current = ringing
        current = current or next((c for c in top if c.get('state')==4),None) or (top[0] if top else {})
        if self.current.get('id') != current.get('id'): self.stop_tone()
        self.current = current
        if current: self.selected = current['id']; self.last_call = current
        signature = json.dumps([self.state,self.audio,self.selected,self.keypad_open,self.sims,ready],sort_keys=True)
        if signature == self.signature: return
        self.signature = signature; clear(self.body); clear(self.primary); self.elapsed_label = None
        if not current:
            audio_dialog = self.audio_dialog; self.audio_dialog = None
            if audio_dialog and audio_dialog.get_parent() is not None: audio_dialog.set_sensitive(False); audio_dialog.close()
            self.stop_tone()
            self.body.append(Adw.StatusPage(title='Call ended' if self.last_call else 'No current call',description=self.last_call.get('disconnectReason') or ('The call remains on your phone.' if not ready else 'Your phone is ready.'),icon_name='call-stop-symbolic'))
            self.primary.append(button('Close',self.close)); return
        self.body.set_sensitive(ready); self.primary.set_sensitive(ready); self.body.set_spacing(12 if self.keypad_open else 24)
        if len(top)>1:
            choices = group('Your calls')
            for call in top:
                pick = row(call.get('name') or call.get('number') or 'Unknown caller',call.get('status',''),lambda c=call:self.select(c['id']))
                if call['id']==self.selected: pick.add_prefix(Gtk.Image(icon_name='emblem-ok-symbolic'))
                choices.add(pick)
            self.body.append(choices)
        avatar = Adw.Avatar(size=88,text=current.get('name',''),show_initials=True,halign=Gtk.Align.CENTER); avatar.set_visible(not self.keypad_open); self.body.append(avatar)
        self.load_avatar(avatar,current)
        self.body.append(text('Conference call' if current.get('conference') else current.get('name') or 'Unknown caller','call-name',wrap=True,xalign=0.5))
        show_numbers = self.app.phone_settings.get(self.path,{}).get('showNumbers',True)
        if not self.keypad_open and current.get('number') and show_numbers and current.get('number')!=current.get('name'): self.body.append(text(current['number'],'title-3',xalign=0.5))
        if not self.keypad_open: self.body.append(text(current.get('simLabel') or 'Phone account','dim-label',xalign=0.5))
        self.elapsed_label = text(current.get('status',''),'title-2',xalign=0.5); self.body.append(self.elapsed_label); self.tick()
        if current.get('canAnswer'):
            if any(c.get('state')==4 for c in top): self.body.append(text('Call waiting · Android manages your other call when you answer.','dim-label',wrap=True))
            decline = button('Decline',lambda:self.action('rejectCall'), 'destructive-action'); decline.add_css_class('call-primary'); self.primary.append(decline)
            answer = button('Answer',lambda:self.action('answerCall'), 'suggested-action'); answer.add_css_class('call-primary'); self.primary.append(answer)
        else:
            controls = Gtk.Grid(column_homogeneous=True,row_spacing=10,column_spacing=10)
            actions = [
                ('Unmute' if self.state.get('muted') else 'Mute', lambda:self.rpc('setMuted',{'enabled':not self.state.get('muted',False)}),bool(current.get('capabilities',0)&64)),
                ('Keypad',self.toggle_keypad,current.get('state')==4),
                ('Audio',self.show_audio,bool(self.state.get('endpoints'))),
                ('Resume' if current.get('state')==3 else 'Hold',lambda:self.action('resumeCall' if self.current.get('state')==3 else 'holdCall'),current.get('canResume') or current.get('canHold')),
                ('Add call',lambda:self.app.show_phone(self.path,'keypad'),self.state.get('canAddCall',False)),
                ('Swap',lambda:self.action('swapCalls'),current.get('canSwap') or any(c.get('canResume') for c in top)),
            ]
            for index,(title,callback,enabled) in enumerate(actions):
                control_button = button(title,callback); control_button.set_sensitive(bool(enabled)); controls.attach(control_button,index%3,index//3,1,1)
            self.body.append(controls)
            endpoint = next((e.get('name') for e in self.state.get('endpoints',[]) if e.get('id')==self.state.get('currentEndpointId')),'Audio managed by phone')
            if not self.keypad_open: self.body.append(text(endpoint,'dim-label',xalign=0.5,wrap=True))
            if self.keypad_open and current.get('state')==4: self.body.append(keypad(self.start_tone,self.stop_tone))
            if current.get('canMerge'): self.body.append(button('Merge calls',lambda:self.action('mergeCall')))
            if current.get('canSplit'): self.body.append(button('Separate from conference',lambda:self.action('splitCall')))
            if current.get('state') == 8:
                choose = group('Choose calling SIM')
                for account in self.sims:
                    if not current.get('accountChoices') or account['id'] in current['accountChoices']:
                        choose.add(row(account['label'], action=lambda a=account:self.action('selectCallAccount',extra={'simId':a['id']})))
                self.body.append(choose)
            participants = current.get('children',[])
            if participants:
                people = group('Conference participants'); self.body.append(people)
                for participant in (c for c in calls if c.get('id') in participants):
                    person = row(participant.get('name') or participant.get('number') or 'Participant',participant.get('status',''))
                    if participant.get('canSplit'): person.add_suffix(button('Separate',lambda p=participant:self.action('splitCall',p)))
                    if participant.get('canEnd'): person.add_suffix(button('End',lambda p=participant:self.action('endCall',p),'destructive-action'))
                    people.add(person)
            end = button('End call',lambda:self.action('endCall'),'destructive-action'); end.add_css_class('call-primary'); end.set_sensitive(current.get('canEnd',False)); self.primary.append(end)
        post = self.state.get('postDialWait')
        if post:
            waiting = group('Send additional tones?',post.get('digits',''))
            waiting.add(button('Send',lambda:self.rpc('continuePostDial',{'callId':post['callId'],'proceed':True}),'suggested-action'))
            waiting.add(button('Cancel',lambda:self.rpc('continuePostDial',{'callId':post['callId'],'proceed':False}))); self.body.append(waiting)
        details = group('Call details'); self.body.append(details)
        details.add(row('Direction',{0:'Unknown',1:'Incoming',2:'Outgoing'}.get(current.get('direction'),'Unknown')))
        if current.get('disconnectReason'): details.add(row('Phone status',current['disconnectReason']))
        if self.audio.get('state') in ('active','waiting'): details.add(row('Computer audio',self.audio.get('error') or self.audio['state']))

    def load_avatar(self, avatar, call):
        key = (call.get('id'),call.get('photoUri'))
        def display(data):
            if not data: return
            try:
                loader = GdkPixbuf.PixbufLoader.new_with_type('jpeg'); loader.write(base64.b64decode(data)); loader.close()
                avatar.set_custom_image(Gdk.Texture.new_for_pixbuf(loader.get_pixbuf()))
            except (GLib.Error,ValueError): pass
        if key == self.photo_key: display(self.photo_data); return
        self.photo_key = key; self.photo_data = None
        if not call.get('photoUri'): return
        def received(result):
            if self.photo_key == key and self.app.bridge.ready(self.path):
                self.photo_data = (result or {}).get('photo'); display(self.photo_data); self.signature = None; self.update()
        self.rpc('getCallPhoto',{'callId':call['id']},received,lambda _:None)

    def select(self, call_id):
        self.selected = call_id; self.signature = None; self.update()

    def toggle_keypad(self):
        self.stop_tone(); self.keypad_open = not self.keypad_open; self.signature = None; self.update()

    def start_tone(self, digit):
        self.stop_tone()
        if self.current.get('state') != 4: return
        self.tone_call = self.current['id']; self.rpc('sendDtmf',{'callId':self.tone_call,'digit':digit})
        self.tone_source = GLib.timeout_add(3000,lambda:(self.stop_tone(),False)[1])

    def stop_tone(self):
        if self.tone_source: GLib.source_remove(self.tone_source); self.tone_source = None
        if self.tone_call:
            call_id = self.tone_call; self.tone_call = None
            if self.app.bridge.ready(self.path): self.rpc('stopDtmf',{'callId':call_id},failed=lambda _:None)

    def tick(self):
        if self.elapsed_label:
            call = self.current; since = call.get('connectedAt',0)
            self.elapsed_label.set_label(duration((time.time()*1000-since)/1000) if call.get('state')==4 and since>0 else call.get('status',''))
        return True

    def show_audio(self):
        box = content_box(); section = group('Phone audio', 'Choose any endpoint reported by Android.'); box.append(section)
        dialog = Adw.Dialog(title='Call audio',content_width=540,content_height=600); self.audio_dialog = dialog
        dialog.connect('closed',lambda widget:setattr(self,'audio_dialog',None) if self.audio_dialog is widget else None)
        toolbar = Adw.ToolbarView(); toolbar.add_top_bar(Adw.HeaderBar(title_widget=Adw.WindowTitle(title='Call audio'))); toolbar.set_content(scrolled(box)); dialog.set_child(toolbar)
        for endpoint in self.state.get('endpoints',[]):
            item = row(endpoint.get('name') or 'Audio device', 'Current device' if endpoint['id']==self.state.get('currentEndpointId') else '',
                lambda e=endpoint:self.phone_audio(e['id'],dialog)); section.add(item)
        computer = group('Computer audio', 'Bluetooth hands-free is required. Calling stays on the phone.'); box.append(computer)
        if self.audio.get('state') in ('active','waiting'):
            computer.add(row('Computer audio',self.audio.get('error') or self.audio['state']))
            computer.add(button('Use phone audio',lambda:self.stop_computer_audio(dialog)))
            mute = button('Unmute computer microphone' if self.audio.get('muted') else 'Mute computer microphone',lambda:self.app.bridge.transport(self.path,'audio_mute',{'muted':not self.audio.get('muted',False)},lambda _:dialog.close(),self.error)); computer.add(mute)
        def loaded(result):
            devices = result.get('devices',[])
            if not devices:
                computer.add(row('No paired call audio phone',result.get('error') or 'Pair your phone in Bluetooth settings and enable calls for this computer.')); return
            phones = Adw.ComboRow(title='Bluetooth phone',model=Gtk.StringList.new([d.get('name') or d['address'] for d in devices])); computer.add(phones)
            choices = {}
            for field,title,key in [('output','Computer output','outputs'),('microphone','Computer microphone','microphones')]:
                items = [{'id':'','name':'System default'}]+result.get(key,[]); choices[field] = items
                picker = Adw.ComboRow(title=title,model=Gtk.StringList.new([v.get('name') or v['id'] or 'System default' for v in items]))
                saved = self.audio.get(field,self.audio_selection.get(field,'')); index = next((i for i,v in enumerate(items) if v['id']==saved),0); picker.set_selected(index)
                self.audio_selection[field] = items[index]['id']
                def selected(picker,_,f=field,items=items):
                    index = picker.get_selected()
                    if index < len(items):
                        self.audio_selection[f] = items[index]['id']
                        if self.audio.get('state') in ('active','waiting'): self.app.bridge.transport(self.path,'audio_select',dict(self.audio_selection),failed=self.error)
                picker.connect('notify::selected',selected); computer.add(picker)
            computer.add(button('Use computer audio',lambda:self.start_computer_audio(devices[phones.get_selected()]['address'],dialog),'suggested-action'))
        self.app.bridge.transport(self.path,'audio_devices',done=loaded,failed=self.error); dialog.present(self)

    def phone_audio(self, endpoint_id, dialog):
        self.app.audio_pending.pop(self.path,None)
        def routed(_): self.rpc('setAudioEndpoint',{'endpointId':endpoint_id},lambda _:dialog.close())
        if self.audio.get('state') in ('active','waiting'): self.app.bridge.transport(self.path,'audio_yield',done=routed,failed=self.error)
        else: routed(None)

    def stop_computer_audio(self, dialog):
        self.app.audio_pending.pop(self.path,None)
        self.app.bridge.transport(self.path,'audio_yield',done=lambda _:self.app.bridge.transport(self.path,'route',{'route':'phone'},lambda _:dialog.close(),self.error),failed=self.error)

    def start_computer_audio(self, address, dialog):
        # The Android route event, not an arbitrary sleep, starts desktop audio.
        pending = {'address':address,'selection':dict(self.audio_selection),'deadline':time.monotonic()+6,'version':None,'target':None}
        self.app.audio_pending[self.path] = pending
        def expired():
            if self.app.audio_pending.get(self.path) is pending:
                self.app.audio_pending.pop(self.path,None); self.error('The phone did not confirm this computer as its call audio device.')
            return False
        GLib.timeout_add(6000,expired)
        def requested(reply):
            if self.app.audio_pending.get(self.path) is not pending: return
            if not reply or reply.get('selectionVersion',-1)<0 or not reply.get('bluetooth_address'):
                self.app.audio_pending.pop(self.path,None); self.error('Update Unity Phone and Unity on Android to confirm call audio choices.'); return
            pending['version']=reply['selectionVersion']; pending['target']=reply['bluetooth_address'].upper()
            self.app.changed(); dialog.close()
        def failed(message):
            if self.app.audio_pending.get(self.path) is pending: self.app.audio_pending.pop(self.path,None)
            self.error(message)
        self.app.bridge.transport(self.path,'route',{'route':'desktop'},requested,failed)


class App(Adw.Application):
    def __init__(self, bridge_factory=Bridge):
        super().__init__(application_id='org.unityconnect.Unity.Phone',flags=Gio.ApplicationFlags.HANDLES_COMMAND_LINE)
        self.bridge_factory = bridge_factory; self.window = None; self.call_windows = {}; self.audio_pending = {}; self.phone_settings = {}; self.settings_cursors = {}
        self.live_ids = set(); self.notified = {}; self.background_started = False
        self.preferences = {'theme':'system','background':True}
        self.preference_path = Path(GLib.get_user_config_dir())/'unity-phone/preferences.json'
        self.add_main_option('device',0,GLib.OptionFlags.NONE,GLib.OptionArg.STRING,'Show calls for a paired phone','DEVICE')
        self.add_main_option('background',0,GLib.OptionFlags.NONE,GLib.OptionArg.NONE,'Wait for phone calls without opening a window',None)

    def do_startup(self):
        Adw.Application.do_startup(self)
        Gtk.Window.set_default_icon_name('org.unityconnect.Unity.Phone')
        try:
            saved = json.loads(self.preference_path.read_text())
            if saved.get('theme') in ('system','light','dark'): self.preferences['theme'] = saved['theme']
            if type(saved.get('background')) is bool: self.preferences['background'] = saved['background']
        except (OSError,ValueError): pass
        self.apply_theme(); self.hold()
        provider = Gtk.CssProvider(); provider.load_from_string(CSS); Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(),provider,Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
        for name,callback,signature in [('quit',lambda _:self.quit(),None),('about',lambda _:self.about(),None),
                ('show-call',lambda target:self.show_calls('/org/unityconnect/devices/d_'+target),'s'),
                ('answer',lambda target:self.notification_action('answerCall',target),'s'),('reject',lambda target:self.notification_action('rejectCall',target),'s')]:
            action = Gio.SimpleAction.new(name,GLib.VariantType.new(signature) if signature else None)
            action.connect('activate',lambda _,value,cb=callback:cb(value.unpack() if value else None)); self.add_action(action)
        self.set_accels_for_action('app.quit',['<primary>q'])
        self.bridge = self.bridge_factory(self.changed,self.error)

    def apply_theme(self):
        Adw.StyleManager.get_default().set_color_scheme({'system':Adw.ColorScheme.DEFAULT,'light':Adw.ColorScheme.FORCE_LIGHT,'dark':Adw.ColorScheme.FORCE_DARK}[self.preferences['theme']])

    def set_preference(self, key, value):
        self.preferences[key] = value
        try:
            self.preference_path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
            Gio.File.new_for_path(str(self.preference_path)).replace_contents((json.dumps(self.preferences)+'\n').encode(),None,False,Gio.FileCreateFlags.PRIVATE,None)
        except (OSError,GLib.Error) as error: self.error(str(error))
        self.apply_theme()
        if key=='background' and not value and not any(w.get_visible() for w in self.get_windows()): self.quit()

    def changed(self):
        if self.window: self.window.update()
        for window in list(self.call_windows.values()): window.update()
        live = set()
        for path,item in self.bridge.devices.items():
            if not self.bridge.ready(path): continue
            control = item.get('state',{}).get('call_control',{}); state = control.get('phone_state',{})
            event = control.get('phone_event',{})
            cursor = (event.get('sequence'),event.get('timestamp'))
            if event.get('event') == 'PHONE_SETTINGS_CHANGED' and self.settings_cursors.get(path)!=cursor:
                self.settings_cursors[path] = cursor; self.bridge.execute(path,'getPhoneSettings',done=lambda s,p=path:self.got_settings(p,s),failed=lambda _:None)
            for call in state.get('calls',[]):
                if call.get('state') in (7,10) or call.get('parentId'): continue
                key = (path,call['id']); live.add(key)
                if key not in self.live_ids:
                    self.show_calls(path)
                    if path not in self.phone_settings: self.bridge.execute(path,'getPhoneSettings',done=lambda s,p=path:self.got_settings(p,s),failed=lambda _:None)
                phase = 'ringing' if call.get('canAnswer') else 'active'
                if self.notified.get(key) != phase:
                    notice = Gio.Notification.new('Incoming call' if phase=='ringing' else 'Call on '+item.get('name','phone'))
                    notice.set_body(call.get('name') or call.get('number') or 'Unknown caller')
                    notice.set_icon(Gio.ThemedIcon.new('call-start-symbolic'))
                    notice.set_priority(Gio.NotificationPriority.URGENT if phase=='ringing' else Gio.NotificationPriority.NORMAL)
                    device_id = item.get('id') or path.rsplit('d_',1)[-1]
                    notice.set_default_action_and_target('app.show-call',GLib.Variant('s',device_id))
                    if phase=='ringing':
                        target = json.dumps([path,call['id']]); notice.add_button_with_target('Answer','app.answer',GLib.Variant('s',target)); notice.add_button_with_target('Decline','app.reject',GLib.Variant('s',target))
                    self.send_notification('call-'+call['id'],notice); self.notified[key] = phase
            if path in self.audio_pending:
                pending = self.audio_pending[path]
                version = state.get('audioSelectionVersion',-1)
                if time.monotonic()>pending['deadline'] or not control.get('calls'):
                    self.audio_pending.pop(path,None)
                elif pending['version'] is not None:
                    if version>pending['version']:
                        # A later choice on either device always wins.
                        self.audio_pending.pop(path,None)
                    elif version==pending['version'] and control.get('route')=='bluetooth' and state.get('bluetoothAddress','').upper()==pending['target']:
                        self.audio_pending.pop(path,None)
                        self.bridge.transport(path,'audio_start',{'address':pending['address'],**pending['selection']},failed=self.error)
        for key in set(self.notified)-live:
            self.withdraw_notification('call-'+key[1]); self.notified.pop(key,None)
        self.live_ids = live
        for path in set(self.phone_settings)-set(self.bridge.devices): self.phone_settings.pop(path,None)
        for path in list(self.phone_settings):
            if not self.bridge.ready(path): self.phone_settings.pop(path,None)
        for path in list(self.audio_pending):
            if not self.bridge.ready(path): self.audio_pending.pop(path,None)

    def got_settings(self, path, settings):
        if self.bridge.ready(path):
            self.phone_settings[path] = settings or {}
            if path in self.call_windows: self.call_windows[path].signature = None; self.call_windows[path].update()

    def notification_action(self, method, target):
        try:
            path,call_id = json.loads(target)
            state = self.bridge.devices.get(path,{}).get('state',{}).get('call_control',{}).get('phone_state',{})
            if any(c.get('id')==call_id and c.get('canAnswer') for c in state.get('calls',[])): self.bridge.execute(path,method,{'callId':call_id})
        except (ValueError,TypeError): pass

    def show_calls(self, path):
        if not path: return
        if path not in self.call_windows: self.call_windows[path] = CallWindow(self,path)
        self.call_windows[path].present()

    def show_phone(self, path=None, page=None):
        if not self.window: self.window = PhoneWindow(self)
        if path: self.window.choose(path)
        else: self.window.update()
        if page:
            for index in range(5):
                item = self.window.nav.get_row_at_index(index)
                if item.page_name==page: self.window.nav.select_row(item); break
        self.window.present()

    def do_activate(self): self.show_phone()

    def do_command_line(self, command_line):
        options = command_line.get_options_dict(); device = options.lookup_value('device',None)
        if device and device.unpack():
            if not valid_device(device.unpack()): return 1
            self.show_calls('/org/unityconnect/devices/d_'+device.unpack())
        elif not options.contains('background'): self.show_phone()
        elif not self.preferences.get('background',True): self.release()
        return 0

    def open_unity(self):
        helper = Path(__file__).resolve().parents[2]/'libexec/unity/unityctl'
        if not helper.is_file(): helper = Path(GLib.find_program_in_path('unityctl') or '/nonexistent')
        try: Gio.Subprocess.new([str(helper),'launch-gtk'],Gio.SubprocessFlags.NONE)
        except GLib.Error as error: self.error(error.message)

    def error(self, message):
        visible = next((w for w in self.call_windows.values() if w.get_visible()),None)
        if visible: visible.error(message)
        elif self.window: self.window.error(message)
        else: print(str(message),file=sys.stderr)

    def about(self):
        dialog = Adw.AboutDialog(application_name='Unity Phone',application_icon='org.unityconnect.Unity.Phone',version='1.2.1',developer_name='Unity',comments='Your Android phone, connected through Unity.')
        dialog.present(self.window or next(iter(self.call_windows.values()),None))

    def do_shutdown(self):
        for window in list(self.call_windows.values()): window.stop_tone()
        for key in list(self.notified): self.withdraw_notification('call-'+key[1])
        Adw.Application.do_shutdown(self)


if __name__ == '__main__': raise SystemExit(App().run(sys.argv))
