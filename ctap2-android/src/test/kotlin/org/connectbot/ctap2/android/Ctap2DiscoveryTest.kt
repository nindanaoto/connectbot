/*
 * ConnectBot: simple, powerful, open-source SSH client for Android
 * Copyright 2025-2026 Kenny Root
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.connectbot.ctap2.android

import android.app.Activity
import android.content.Context
import android.hardware.usb.UsbDevice
import com.yubico.yubikit.android.YubiKitManager
import com.yubico.yubikit.android.transport.usb.UsbYubiKeyDevice
import com.yubico.yubikit.core.fido.FidoConnection
import com.yubico.yubikit.core.util.Callback
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.io.IOException

class Ctap2DiscoveryTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun publishesOnlyDevicesWithAnOpenableFidoInterface() = runTest {
        mockConstruction(YubiKitManager::class.java).use { sdk ->
            val unrelatedDevice = mock(UsbYubiKeyDevice::class.java)
            val securityKey = mock(UsbYubiKeyDevice::class.java)
            val usbDevice = mock(UsbDevice::class.java)
            val connection = mock(FidoConnection::class.java)
            `when`(unrelatedDevice.openConnection(FidoConnection::class.java)).thenThrow(IOException("No FIDO interface"))
            `when`(securityKey.openConnection(FidoConnection::class.java)).thenReturn(connection)
            `when`(securityKey.usbDevice).thenReturn(usbDevice)
            `when`(usbDevice.productName).thenReturn("Security key")

            val detectedNames = mutableListOf<String?>()
            val discovery = Ctap2Discovery(
                mock(Context::class.java),
                { _, name -> detectedNames.add(name) },
                { },
                { },
                MutableStateFlow(Fido2ConnectionState.Disconnected),
                backgroundScope,
                Ctap2DeviceWorker(StandardTestDispatcher(testScheduler)),
            )
            doAnswer { invocation ->
                val callback = invocation.getArgument<Callback<UsbYubiKeyDevice>>(1)
                callback.invoke(unrelatedDevice)
                callback.invoke(securityKey)
                null
            }.`when`(sdk.constructed().single()).startUsbDiscovery(any(), any())

            discovery.use {
                it.startUsbDiscovery()
                runCurrent()
                assertEquals(listOf("Security key"), detectedNames)
                verify(connection).close()
            }
        }
    }

    @Test
    fun repeatedUsbStartIsIdempotentAndCloseStopsDiscovery() {
        mockConstruction(YubiKitManager::class.java).use { sdk ->
            var disconnects = 0
            val discovery = Ctap2Discovery(
                mock(Context::class.java),
                { _, _ -> },
                { },
                { disconnects++ },
                MutableStateFlow(Fido2ConnectionState.Disconnected),
                TestScope(),
                Ctap2DeviceWorker(StandardTestDispatcher()),
            )
            discovery.startUsbDiscovery()
            discovery.startUsbDiscovery()
            discovery.close()
            val manager = sdk.constructed().single()
            verify(manager, times(1)).startUsbDiscovery(any(), any())
            verify(manager).stopUsbDiscovery()
            assertEquals(1, disconnects)
        }
    }

    @Test
    fun closeStopsNfcDiscoveryForActiveActivity() {
        mockConstruction(YubiKitManager::class.java).use { sdk ->
            val activity = mock(Activity::class.java)
            val discovery = Ctap2Discovery(
                mock(Context::class.java),
                { _, _ -> },
                { },
                { },
                MutableStateFlow(Fido2ConnectionState.Disconnected),
                TestScope(),
                Ctap2DeviceWorker(StandardTestDispatcher()),
            )
            discovery.startNfcDiscovery(activity)
            discovery.close()
            verify(sdk.constructed().single()).stopNfcDiscovery(activity)
        }
    }

    @Test
    fun failedStopDoesNotRetainActivity() {
        val settings = org.mockito.Mockito.withSettings().defaultAnswer { call ->
            if (call.method.name == "stopNfcDiscovery") throw IllegalStateException("reader unavailable")
            org.mockito.Answers.RETURNS_DEFAULTS.answer(call)
        }
        mockConstruction(YubiKitManager::class.java, settings).use { sdk ->
            val activity = mock(Activity::class.java)
            val discovery = Ctap2Discovery(
                mock(Context::class.java),
                { _, _ -> },
                { },
                { },
                MutableStateFlow(Fido2ConnectionState.Disconnected),
                TestScope(),
                Ctap2DeviceWorker(StandardTestDispatcher()),
            )
            discovery.startNfcDiscovery(activity)
            discovery.stopNfcDiscovery(activity)
            discovery.close()
            verify(sdk.constructed().single(), times(1)).stopNfcDiscovery(activity)
        }
    }
}
