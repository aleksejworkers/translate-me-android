// Check without a phone, natively or under qemu-aarch64.
#include <exception>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "translator.h"

#ifdef __ANDROID__
// The static check has no liblog; engine messages are not needed there.
#include <cstdarg>
extern "C" int __android_log_write(int, const char*, const char*) { return 0; }
extern "C" int __android_log_vprint(int, const char*, const char*, va_list) { return 0; }
#endif

// All models live in one process, as in the app: "MODEL VOCAB SHORTLIST" may be repeated.
// Then every line goes through them one after another, like Russian - English - German - English - Russian.
int main(int argc, char** argv) {
  if (argc < 4 || argc % 3 != 1) {
    std::cerr << "usage: translate_cli MODEL VOCAB SHORTLIST [MODEL VOCAB SHORTLIST]...\n";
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
    // The app frees models when another language is chosen; the rest must keep working.
    while (chain.size() > 1) {
      chain.erase(chain.begin());
      if (chain.back()->translate("1").empty()) throw std::runtime_error("broken after freeing a model");
    }
  } catch (const std::exception& e) {
    std::cerr << "error: " << e.what() << "\n";
    return 1;
  }
}
