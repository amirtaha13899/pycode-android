package com.pycode.ide;

import com.pycode.ide.IPythonCallback;

interface IPythonService {
    void setCallback(IPythonCallback callback);
    void run(String code, String filename, String workspace);
    void provideInput(String requestId, String value);
    void stop();
}
