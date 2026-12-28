// Check without a phone, natively or under qemu-aarch64: translate_cli MODEL VOCAB SHORTLIST < lines.txt
#include <iostream>

#include "translator.h"

#ifdef __ANDROID__
// The static check has no liblog; engine messages are not needed there.
#include <cstdarg>
extern "C" int __android_log_write(int, const char*, const char*) { return 0; }
extern "C" int __android_log_vprint(int, const char*, const char*, va_list) { return 0; }
#endif

int main(int argc, char** argv) {
  if (argc != 4) {
    std::cerr << "usage: translate_cli MODEL VOCAB SHORTLIST\n";
    return 2;
  }
  translateme::Translator translator(argv[1], argv[2], argv[3]);
  for (std::string line; std::getline(std::cin, line);) std::cout << translator.translate(line) << std::endl;
}
