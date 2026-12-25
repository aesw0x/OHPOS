package com.example.ui.screens

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.PrinterPreferencesRepository
import com.example.data.RestaurantProfile
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val profileDao = AppDatabase.getDatabase(application).restaurantProfileDao()
    private val printerPrefRepo = PrinterPreferencesRepository(application)

    val profile: StateFlow<RestaurantProfile?> = profileDao.getProfile()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    fun saveProfile(profile: RestaurantProfile) {
        viewModelScope.launch {
            val sanitized = profile.copy(
                id = 1,
                name = profile.name.trim(),
                businessType = profile.businessType.trim(),
                phone = profile.phone.trim(),
                email = profile.email.trim(),
                address = profile.address.trim(),
                gstNumber = profile.gstNumber.trim(),
                openingTime = profile.openingTime.trim(),
                closingTime = profile.closingTime.trim()
            )
            profileDao.insertProfile(sanitized)
            printerPrefRepo.setResName(sanitized.name)
            printerPrefRepo.setResAddress(sanitized.address)
            printerPrefRepo.setResPhone(sanitized.phone)
            printerPrefRepo.setResGst(sanitized.gstNumber)
        }
    }
}
