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
      : service_(serviceConfig()),
        model_(std::make_shared<marian::bergamot::TranslationModel>(
            marian::bergamot::parseOptionsFromString(config(model, vocab, shortlist), /*validate=*/true, ""))) {}

  std::string translate(std::string text) {
    std::vector<std::string> inputs{std::move(text)};
    std::vector<marian::bergamot::ResponseOptions> options(1);
    return service_.translateMultiple(model_, std::move(inputs), options).front().target.text;
  }

 private:
  static marian::bergamot::BlockingService::Config serviceConfig() {
    marian::bergamot::BlockingService::Config c;
    c.cacheSize = 0;
    c.logger.level = "off";
    return c;
  }

  // The settings Firefox uses for these int8 models.
  static std::string config(const std::string& model, const std::string& vocab, const std::string& shortlist) {
    return "models: [" + model + "]\nvocabs: [" + vocab + ", " + vocab + "]\nshortlist: [" + shortlist +
           ", false]\n"
           "beam-size: 1\nnormalize: 1.0\nword-penalty: 0\nmax-length-break: 128\nmini-batch-words: 1024\n"
           "workspace: 128\nmax-length-factor: 2.0\nskip-cost: true\ncpu-threads: 0\nquiet: true\n"
           "quiet-translation: true\ngemm-precision: int8shiftAlphaAll\nalignment: soft\n";
  }

  marian::bergamot::BlockingService service_;
  std::shared_ptr<marian::bergamot::TranslationModel> model_;
};

}  // namespace translateme
