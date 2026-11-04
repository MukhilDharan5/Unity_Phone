package org.unityconnect.phone

import android.content.ComponentName
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.unityconnect.phone.integration.PhoneIpcService
import org.unityconnect.phone.ipc.IUnityPhone

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=PhoneApplication::class)
class IpcBoundaryTest {
    @Test fun manifestAndRuntimeSignerInventoriesAgree() {
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        val manifestPins=app.resources.getStringArray(R.array.companion_certificates).map { it.lowercase() }.toSet()
        assertEquals(org.unityconnect.phone.integration.CompanionTrust.allCertificates,manifestPins)
        assertTrue(manifestPins.all { it.length==64 })
    }
    @Test fun bindingMustBeExplicitAndUntrustedTransactionsFailBeforeDispatch() {
        val controller=Robolectric.buildService(PhoneIpcService::class.java).create()
        val service=controller.get()
        assertNull(service.onBind(Intent("org.unityconnect.phone.BIND")))
        val binder=service.onBind(Intent().setComponent(ComponentName(service,PhoneIpcService::class.java)))
        assertNotNull(binder)
        val api=IUnityPhone.Stub.asInterface(binder)
        assertThrows(SecurityException::class.java) { api.request("{\"version\":1,\"method\":\"endCall\",\"args\":{\"callId\":\"rogue\"}}") }
        assertThrows(SecurityException::class.java) { api.request("malformed") }
        controller.destroy()
    }
}
