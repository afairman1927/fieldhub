#pragma once
#include <Arduino.h>

// Safe chunked BLE upload and /portals/ directory management for Heltec LittleFS.
void fhPortalSyncBegin();
void fhPortalEmitJson();
bool fhPortalSelectFile(const String& filename, String& errOut);
bool fhPortalSetApName(const String& apNameIn, String& errOut);
String fhPortalGetApName();
String fhPortalGetActiveFile();
bool fhPortalIsRunning();
bool fhPortalStart(const String& optionalApName, String& errOut);
void fhPortalStop();
bool fhPortalDeleteFile(const String& filename, String& errOut);

// Chunked base64 file upload restricted to /portals/*.html, /oui_db.csv, /protected_macs.txt.
bool fhUploadBegin(const String& path, String& errOut);
bool fhUploadData(const String& b64Chunk, String& errOut);
bool fhUploadEnd(String& savedPathOut, size_t& bytesOut, String& errOut);
void fhUploadAbort();
bool fhUploadActive();
