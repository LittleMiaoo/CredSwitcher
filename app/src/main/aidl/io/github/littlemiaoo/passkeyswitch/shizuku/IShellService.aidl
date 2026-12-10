package io.github.littlemiaoo.passkeyswitch.shizuku;

import android.os.Bundle;

// exec 返回的 Bundle 键："exit"(int)、"out"(String)、"err"(String)
interface IShellService {
    void destroy() = 16777114;
    Bundle exec(in String[] argv) = 1;
}
