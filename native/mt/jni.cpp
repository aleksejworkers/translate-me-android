// JNI bridge to Bergamot. Text crosses as UTF-8 byte arrays: JNI strings use a modified UTF-8 that breaks emoji.
#include <jni.h>

#include <exception>
#include <string>

#include "translator.h"

using translateme::Translator;

namespace {

void raise(JNIEnv* env, const char* what) {
  env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), what);
}

std::string bytes(JNIEnv* env, jbyteArray a) {
  std::string s(static_cast<size_t>(env->GetArrayLength(a)), '\0');
  env->GetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<jbyte*>(&s[0]));
  return s;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL Java_app_translateme_engine_MtNative_load(JNIEnv* env, jclass, jbyteArray model,
                                                                            jbyteArray vocab, jbyteArray shortlist) {
  try {
    return reinterpret_cast<jlong>(new Translator(bytes(env, model), bytes(env, vocab), bytes(env, shortlist)));
  } catch (const std::exception& e) {
    raise(env, e.what());
    return 0;
  }
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_app_translateme_engine_MtNative_translate(JNIEnv* env, jclass,
                                                                                      jlong handle, jbyteArray text) {
  try {
    const std::string out = reinterpret_cast<Translator*>(handle)->translate(bytes(env, text));
    jbyteArray result = env->NewByteArray(static_cast<jsize>(out.size()));
    if (result != nullptr) {
      env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
    }
    return result;
  } catch (const std::exception& e) {
    raise(env, e.what());
    return nullptr;
  }
}

extern "C" JNIEXPORT void JNICALL Java_app_translateme_engine_MtNative_free(JNIEnv*, jclass, jlong handle) {
  delete reinterpret_cast<Translator*>(handle);
}
