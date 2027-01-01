package com.draftrescue

import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider

class DraftRescuePackage : BaseReactPackage() {
  override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
    if (name == DraftRescueModule.NAME) DraftRescueModule(reactContext) else null

  override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
    mapOf(
      DraftRescueModule.NAME to ReactModuleInfo(
        DraftRescueModule.NAME, DraftRescueModule::class.java.name,
        /* canOverrideExistingModule */ false, /* needsEagerInit */ false,
        /* isCxxModule */ false, /* isTurboModule */ true,
      )
    )
  }
}
