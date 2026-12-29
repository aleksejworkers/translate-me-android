// Check without a phone, natively or under qemu-aarch64.
#include <exception>
#include <iostream>
#include <memory>
#include <string>
#include <vector>

#include "translator.h"

#ifdef __ANDROID__
// The static check has no liblog; engine messages are not needed there.
#include <cstdarg>
extern "C" int __android_log_write(int, const char*, const char*) { return 0; }
extern "C" int __android_log_vprint(int, const char*, const char*, va_list) { return 0; }
#endif

// Both directions live in one process, as in the app: "MODEL VOCAB SHORTLIST" may be given twice.
// Then every line is translated by the first model and its result by the second one.
int main(int argc, char** argv) {
  if (argc != 4 && argc != 7) {
    std::cerr << "usage: translate_cli MODEL VOCAB SHORTLIST [MODEL VOCAB SHORTLIST]\n";
    return 2;
  }
  std::vector<std::unique_ptr<translateme::Translator>> chain;
  try {
    for (int i = 1; i < argc; i += 3) {
      chain.push_back(std::make_unique<translateme::Translator>(argv[i], argv[i + 1], argv[i + 2]));
      // The app loads the second direction only after the first one has been used.
      chain.back()->translate("1");
    }
    for (std::string line; std::getline(std::cin, line);) {
      for (auto& translator : chain) std::cout << (line = translator->translate(line)) << std::endl;
    }
  } catch (const std::exception& e) {
    std::cerr << "error: " << e.what() << "\n";
    return 1;
  }
}
