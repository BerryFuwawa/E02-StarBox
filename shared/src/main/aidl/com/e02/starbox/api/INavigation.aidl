package com.e02.starbox.api;
import android.os.Bundle;
import com.e02.starbox.api.INavigationCallback;
interface INavigation {
 Bundle getCapabilities();
 Bundle requestAccess(String packageName);
 Bundle begin(INavigationCallback callback);
 Bundle submit(String sessionId, in Bundle navigation);
 Bundle end(String sessionId);
 // Appended in API 3; the five API 1/2 transaction IDs above remain unchanged.
 Bundle requestPhysicalAccess(String packageName);
 Bundle beginPhysical(INavigationCallback callback);
 Bundle getState(String sessionId);
 Bundle beginPhysicalTest(INavigationCallback callback);
 // API 4: lane permission is independent of all earlier grants; existing IDs remain unchanged.
 Bundle requestLaneAccess(String packageName);
 Bundle beginLaneSession(INavigationCallback callback);
 Bundle beginLaneTest(INavigationCallback callback);
 // Optional API 4 capability. Earlier transaction IDs remain unchanged.
 Bundle endWithReason(String sessionId, String reason);
}
