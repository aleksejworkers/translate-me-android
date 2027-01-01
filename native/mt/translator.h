// Thin wrapper around one Bergamot model (one direction). Shared by the JNI bridge and the desktop test.
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/service.h"
#include "translator/translation_model.h"

namespace translateme {

class Translator {
 public:
  Translator(const std::string& model, const std::string& vocab, const std::string& shortlist)
      : model_(std::make_shared<marian::bergamot::TranslationModel>(
            marian::bergamot::parseOptionsFromString(config(model, vocab, shortlist), /*validate=*/true, ""))) {}

  std::string translate(std::string text) {
    std::vector<std::string> inputs{std::move(text)};
    std::vector<marian::bergamot::ResponseOptions> options(1);
    return service().translateMultiple(model_, std::move(inputs), options).front().target.text;
  }

 private:
  // One for all models: every service registers the same global logger names, so a second one throws
  // "logger with name 'general' already exists". Never destroyed, because models may outlive static objects.
  static marian::bergamot::BlockingService& service() {
    static auto* shared = [] {
      marian::bergamot::BlockingService::Config c;
      c.cacheSize = 0;
      c.logger.level = "off";
      return new marian::bergamot::BlockingService(c);
    }();
    return *shared;
  }

  // An empty shortlist path means a full-size model from scripts/convert-mt.py: it has no precomputed activation
  // scales, and its caller splits the text into sentences. Otherwise these are the settings Firefox uses for its
  // int8 models, except max-length-factor: with its 2.0 a one-word text is cut in the middle ("Hello" gave "Здравству").
  static std::string config(const std::string& model, const std::string& vocab, const std::string& shortlist) {
    const bool full = shortlist.empty();
    return "models: [" + model + "]\nvocabs: [" + vocab + ", " + vocab + "]\n" +
           (full ? "gemm-precision: int8shiftAll\nssplit-mode: sentence\nmax-length-break: 256\nmini-batch-words: 2048\n"
                 : "gemm-precision: int8shiftAlphaAll\nmax-length-break: 128\nmini-batch-words: 1024\nshortlist: [" + shortlist + ", false]\n") +
           "beam-size: 1\nnormalize: 1.0\nword-penalty: 0\n"
           "workspace: 128\nmax-length-factor: 6.0\nskip-cost: true\ncpu-threads: 0\nquiet: true\n"
           "quiet-translation: true\nalignment: soft\n";
  }

  std::shared_ptr<marian::bergamot::TranslationModel> model_;
};

}  // namespace translateme
