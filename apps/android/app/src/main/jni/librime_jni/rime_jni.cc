// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

#include <rime/wanwen_alt.h>
#include <rime/wanwen_guard.h>
#include <rime/wanwen_perf.h>
#include <rime/wanwen_spatial.h>
#include <rime_api.h>

#include <memory>
#include <sstream>
#include <string>
#include <vector>

#include <rime/commit_history.h>
#include <rime/composition.h>
#include <rime/context.h>
#include <rime/dict/user_dictionary.h>
#include <rime/menu.h>
#include <rime/service.h>

#include "frontend.h"
#include "jni-utils.h"
#include "objconv.h"
#include "session.h"

#define MAX_BUFFER_LENGTH 2048

extern void rime_require_module_lua();
extern void rime_require_module_octagram();
// librime is compiled as a static library, we have to link modules explicitly
//
// librime-predict **不再注册**：联想已改成纯客户端（`wanwen/predict/PredictionEngine`），
// 方案里不再有 `predictor` / `predict_translator`。注册它只会在每次启动时多打两行
// `registering component: predictor / predict_translator`，并让引擎白读一遍
// `predict.db`。插件源码目录仍在仓库，但已不编入 `RIME_PLUGINS`；要恢复需把
// `librime-predict` 加回 `cmake/Rime.cmake` 的 `RIME_PLUGINS`，再恢复上面这行注册。
static void declare_librime_module_dependencies() {
  rime_require_module_lua();
  rime_require_module_octagram();
}

class Rime {
 public:
  Rime() : rime(rime_get_api()) {}
  Rime(Rime const&) = delete;
  void operator=(Rime const&) = delete;

  static Rime& Instance() {
    static Rime instance;
    return instance;
  }

  void startup(bool fullCheck,
               const RimeNotificationHandler& notificationHandler) {
    if (!rime) return;
    const char* userDir = getenv("RIME_USER_DATA_DIR");
    const char* sharedDir = getenv("RIME_SHARED_DATA_DIR");
    const char* versionName = getenv("RIME_DISTRIBUTION_VERSION");

    RIME_STRUCT(RimeTraits, trime_traits)
    trime_traits.shared_data_dir = sharedDir;
    trime_traits.user_data_dir = userDir;
    trime_traits.log_dir = "";  // set empty log_dir to log to logcat only
    trime_traits.app_name = "rime.trime";
    trime_traits.distribution_name = "Trime";
    trime_traits.distribution_code_name = "trime";
    trime_traits.distribution_version = versionName;

    rime->setup(&trime_traits);
    rime->initialize(&trime_traits);
    rime->set_notification_handler(notificationHandler, GlobalRef->jvm);
    rime->start_maintenance(fullCheck);
  }

  bool deploySchema(std::string_view schemaFile) {
    return rime->deploy_schema(schemaFile.data());
  }

  bool deployConfigFile(std::string_view configFile,
                        std::string_view versionKey) {
    return rime->deploy_config_file(configFile.data(), versionKey.data());
  }

  bool processKey(int keycode, int mask) {
    return rime->process_key(session(), keycode, mask);
  }

  int processKeysBatch(const std::vector<int>& keys, int mask) {
    if (keys.empty()) return 0;
    auto session_id = session();
    auto s = rime::Service::instance().GetSession(
        static_cast<rime::SessionId>(session_id));
    if (!s) return 0;
    constexpr int kBackSpace = 0xff08;
    s->SetDeferCompose(true);
    int handled = 0;
    for (int keycode : keys) {
      if (!rime->process_key(session_id, keycode, mask)) break;
      ++handled;
      if (keycode == kBackSpace) {
        auto* ctx = s->context();
        if (!ctx || ctx->input().empty()) {
          // 组合串删空：立即收口一次构图再判断是否还有组合。
          // 若已不处于组合态，剩余退格必须停在这里交给服务层刷新编辑框
          // （否则延迟构图下 composition 仍非空，后续退格会被引擎吞掉）。
          s->SetDeferCompose(false);
          bool composing = s->context() && s->context()->IsComposing();
          s->SetDeferCompose(true);
          if (!composing) break;
        }
      }
    }
    s->SetDeferCompose(false);
    return handled;
  }

  bool simulateKeySequence(const std::string& sequence) {
    return rime->simulate_key_sequence(session(), sequence.data());
  }

  bool commitComposition() { return rime->commit_composition(session()); }

  void clearComposition() { rime->clear_composition(session()); }

  std::unique_ptr<CommitProto> commit() {
    RIME_STRUCT(RimeCommit, data)
    if (rime->get_commit(session(), &data)) {
      auto p = std::make_unique<CommitProto>(&data);
      rime->free_commit(&data);
      return p;
    }
    return std::make_unique<CommitProto>();
  }

  std::unique_ptr<ContextProto> context(bool includeMenu = true) {
    RIME_STRUCT(RimeContext, data)
    auto s = session();
    if (rime->get_context(s, &data)) {
      auto input = rime->get_input(s);
      auto caretPos = rime->get_caret_pos(s);
      auto p =
          std::make_unique<ContextProto>(&data, input, caretPos, includeMenu);
      rime->free_context(&data);
      return p;
    }
    return std::make_unique<ContextProto>();
  }

  std::unique_ptr<StatusProto> status() {
    RIME_STRUCT(RimeStatus, data)
    if (rime->get_status(session(), &data)) {
      auto p = std::make_unique<StatusProto>(&data);
      rime->free_status(&data);
      return p;
    }
    return std::make_unique<StatusProto>();
  }

  void setOption(std::string_view key, bool value) {
    rime->set_option(session(), key.data(), value);
  }

  bool getOption(std::string_view key) {
    return rime->get_option(session(), key.data());
  }

  std::string currentSchemaId() {
    char result[MAX_BUFFER_LENGTH];
    return rime->get_current_schema(session(), result, MAX_BUFFER_LENGTH)
               ? result
               : "";
  }

  std::vector<SchemaItem> schemaList() {
    std::vector<SchemaItem> result;
    RimeSchemaList list{};
    if (rime->get_schema_list(&list)) {
      result = SchemaItem::fromCList(list);
      rime->free_schema_list(&list);
    }
    return std::move(result);
  }

  bool selectSchema(std::string_view schemaId) {
    return rime->select_schema(session(), schemaId.data());
  }

  std::string rawInput() {
    auto cStr = rime->get_input(session());
    return cStr ? cStr : "";
  }

  size_t caretPosition() { return rime->get_caret_pos(session()); }

  void setCaretPosition(size_t caretPos) {
    rime->set_caret_pos(session(), caretPos);
  }

  bool selectCandidate(size_t index, bool global) {
    if (global) {
      return rime->select_candidate(session(), index);
    } else {
      return rime->select_candidate_on_current_page(session(), index);
    }
  }

  bool deleteCandidate(size_t index, bool global) {
    if (global) {
      return rime->delete_candidate(session(), index);
    } else {
      return rime->delete_candidate_on_current_page(session(), index);
    }
  }

  bool changePage(bool backward) {
    return rime->change_page(session(), backward);
  }

  void syncPrecedingText(const std::string& text) {
    auto sid = session(false);
    if (!sid) return;
    rime::an<rime::Session> sess(rime::Service::instance().GetSession(sid));
    if (!sess) return;
    rime::Context* ctx = sess->context();
    if (!ctx) return;
    auto& history = ctx->commit_history();
    if (text.empty()) {
      history.clear();
    } else if (history.empty() || history.back().text != text) {
      history.Push(rime::CommitRecord("wanwen_ext", text));
    }
  }

  // 联想链路探针（debug 用）：一句话说清「预测段到底存不存在、menu 里有没有词」。
  // 只读，不改任何状态；`Menu::Prepare` 与客户端取候选走的是同一条路。
  std::string debugDump() {
    std::ostringstream out;
    auto sid = session(false);
    if (!sid) {
      return "predcheck: no session";
    }
    rime::an<rime::Session> sess(rime::Service::instance().GetSession(sid));
    if (!sess) {
      return "predcheck: session gone";
    }
    rime::Context* ctx = sess->context();
    if (!ctx) {
      return "predcheck: no context";
    }
    out << "predcheck: input='" << ctx->input() << "' len=" << ctx->input().length()
        << " caret=" << ctx->caret_pos() << " composing=" << (ctx->IsComposing() ? 1 : 0)
        << " hasMenu=" << (ctx->HasMenu() ? 1 : 0);
    out << " opt[prediction]=" << (ctx->get_option("prediction") ? 1 : 0)
        << " opt[_auto_commit]=" << (ctx->get_option("_auto_commit") ? 1 : 0);
    out << " segs=" << ctx->composition().size();
    for (const auto& seg : ctx->composition()) {
      out << " [" << seg.start << "," << seg.end << ") st=" << (int)seg.status
          << " sel=" << seg.selected_index << " tags={";
      for (const auto& tag : seg.tags) {
        out << tag << ",";
      }
      out << "} menu=";
      if (seg.menu) {
        out << seg.menu->Prepare(9) << "/" << seg.menu->candidate_count();
        if (auto cand = seg.menu->GetCandidateAt(0)) {
          out << " first='" << cand->text() << "'";
        }
      } else {
        out << "null";
      }
    }
    out << " hist=" << ctx->commit_history().size();
    if (!ctx->commit_history().empty()) {
      const auto& last = ctx->commit_history().back();
      out << " last{type='" << last.type << "',text='" << last.text << "'}";
    }
    return out.str();
  }

  std::vector<CandidateProto> getCandidates(int startIndex, int limit) {
    std::vector<CandidateProto> result;
    result.reserve(limit);
    RimeCandidateListIterator iter{};
    if (rime->candidate_list_from_index(session(), &iter, startIndex)) {
      int count = 0;
      while (rime->candidate_list_next(&iter)) {
        if (count >= limit) break;
        result.emplace_back(iter.candidate);
        ++count;
      }
      rime->candidate_list_end(&iter);
    }
    return std::move(result);
  }

  std::tuple<int, int, std::vector<CandidateProto>> getBulkCandidates() {
    constexpr int limit = 16;
    auto list = getCandidates(0, limit);
    // use -1 to indicate it's not sure how many candidates now
    auto size = list.size() < limit ? list.size() : -1;
    auto highlighted = rime_get_highlighted_candidate_index(session());
    return std::make_tuple(size, highlighted, std::move(list));
  }

  void exit() {
    session_.reset();
    rime->finalize();
  }

  bool sync() {
    session_.reset();
    return rime->sync_user_data();
  }

 private:
  RimeApi* rime;
  std::shared_ptr<SessionHolder> session_;

  RimeSessionId session(bool requestNewSession = true) {
    if (!session_ && requestNewSession) {
      try {
        auto newSession = std::make_shared<SessionHolder>();
        session_ = newSession;
      } catch (...) {
        session_ = nullptr;
      }
    }
    if (!session_) {
      return 0;
    }
    return session_->id();
  }
};

GlobalRefSingleton* GlobalRef;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* jvm, void* reserved) {
  GlobalRef = new GlobalRefSingleton(jvm);
  declare_librime_module_dependencies();
  return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL Java_com_osfans_trime_core_Rime_startupRime(
    JNIEnv* env, jclass clazz, jstring shared_dir, jstring user_dir,
    jstring version_name, jboolean full_check) {
  // for rime shared data dir
  setenv("RIME_SHARED_DATA_DIR", CString(env, shared_dir), 1);
  // for rime user data dir
  setenv("RIME_USER_DATA_DIR", CString(env, user_dir), 1);
  setenv("RIME_DISTRIBUTION_VERSION", CString(env, version_name), 1);

  auto notificationHandler = [](void* context_object, RimeSessionId session_id,
                                const char* message_type,
                                const char* message_value) {
    auto env = GlobalRef->AttachEnv();
    int type = 0;  // unknown
    if (strcmp(message_type, "schema") == 0) {
      type = 1;
    } else if (strcmp(message_type, "option") == 0) {
      type = 2;
    } else if (strcmp(message_type, "deploy") == 0) {
      type = 3;
    }
    auto vararg = JRef<jobjectArray>(
        env, env->NewObjectArray(1, GlobalRef->Object, nullptr));
    env->SetObjectArrayElement(vararg, 0, JString(env, message_value));
    env->CallStaticVoidMethod(GlobalRef->Rime, GlobalRef->HandleRimeMessage,
                              type, *vararg);
  };

  Rime::Instance().startup(full_check, notificationHandler);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_exitRime(JNIEnv* env, jclass /* thiz */) {
  Rime::Instance().exit();
}

// deployment
extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_deployRimeSchemaFile(JNIEnv* env,
                                                     jclass /* thiz */,
                                                     jstring schema_file) {
  return Rime::Instance().deploySchema(*CString(env, schema_file));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_deployRimeConfigFile(JNIEnv* env,
                                                     jclass /* thiz */,
                                                     jstring file_name,
                                                     jstring version_key) {
  return Rime::Instance().deployConfigFile(*CString(env, file_name),
                                           *CString(env, version_key));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_syncRimeUserData(JNIEnv* env,
                                                 jclass /* thiz */) {
  return Rime::Instance().sync();
}

// input
extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_processRimeKey(JNIEnv* env, jclass /* thiz */,
                                               jint keycode, jint mask) {
  return Rime::Instance().processKey(keycode, mask);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_osfans_trime_core_Rime_processRimeKeysBatch(JNIEnv* env,
                                                      jclass /* thiz */,
                                                      jintArray keycodes,
                                                      jint mask) {
  if (!keycodes) return 0;
  jsize len = env->GetArrayLength(keycodes);
  if (len <= 0) return 0;
  std::vector<int> keys(static_cast<size_t>(len));
  env->GetIntArrayRegion(keycodes, 0, len, keys.data());
  return Rime::Instance().processKeysBatch(keys, mask);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_commitRimeComposition(JNIEnv* env,
                                                      jclass /* thiz */) {
  return Rime::Instance().commitComposition();
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_clearRimeComposition(JNIEnv* env,
                                                     jclass /* thiz */) {
  Rime::Instance().clearComposition();
}

// output
extern "C" JNIEXPORT jobject JNICALL
Java_com_osfans_trime_core_Rime_getRimeCommit(JNIEnv* env, jclass /* thiz */) {
  auto commit = Rime::Instance().commit();
  return rimeCommitToJObject(env, *commit);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_osfans_trime_core_Rime_getRimeContext(JNIEnv* env, jclass /* thiz */) {
  auto context = Rime::Instance().context();
  return rimeContextToJObject(env, *context);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_osfans_trime_core_Rime_getRimeStatus(JNIEnv* env, jclass /* thiz */) {
  auto status = Rime::Instance().status();
  return rimeStatusToJObject(env, *status);
}

// 联想链路探针（只读）：见 Rime::debugDump()
extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_Rime_debugContextDump(JNIEnv* env, jclass /* thiz */) {
  return env->NewStringUTF(Rime::Instance().debugDump().c_str());
}

// runtime options
extern "C" JNIEXPORT void JNICALL Java_com_osfans_trime_core_Rime_setRimeOption(
    JNIEnv* env, jclass /* thiz */, jstring option, jboolean value) {
  Rime::Instance().setOption(*CString(env, option), value);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_getRimeOption(JNIEnv* env, jclass /* thiz */,
                                              jstring option) {
  return Rime::Instance().getOption(*CString(env, option));
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_getRimeSchemaList(JNIEnv* env,
                                                  jclass /* thiz */) {
  return rimeSchemaListToJObjectArray(env, Rime::Instance().schemaList());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_Rime_getCurrentRimeSchema(JNIEnv* env,
                                                     jclass /* thiz */) {
  return env->NewStringUTF(Rime::Instance().currentSchemaId().c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_selectRimeSchema(JNIEnv* env, jclass /* thiz */,
                                                 jstring schema_id) {
  return Rime::Instance().selectSchema(*CString(env, schema_id));
}

// testing
extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_simulateRimeKeySequence(JNIEnv* env,
                                                        jclass /* thiz */,
                                                        jstring key_sequence) {
  return Rime::Instance().simulateKeySequence(CString(env, key_sequence));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_Rime_getRimeRawInput(JNIEnv* env,
                                                jclass /* thiz */) {
  return env->NewStringUTF(Rime::Instance().rawInput().data());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_osfans_trime_core_Rime_getRimeCaretPos(JNIEnv* env,
                                                jclass /* thiz */) {
  return static_cast<jint>(Rime::Instance().caretPosition());
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_setRimeCaretPos(JNIEnv* env, jclass /* thiz */,
                                                jint caret_pos) {
  Rime::Instance().setCaretPosition(caret_pos);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_selectRimeCandidate(JNIEnv* env,
                                                    jclass /* thiz */,
                                                    jint index,
                                                    jboolean global) {
  return Rime::Instance().selectCandidate(index, global);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_deleteRimeCandidate(JNIEnv* env,
                                                    jclass /* thiz */,
                                                    jint index,
                                                    jboolean global) {
  return Rime::Instance().deleteCandidate(index, global);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_changeRimeCandidatePage(JNIEnv* env,
                                                        jclass clazz,
                                                        jboolean backward) {
  return Rime::Instance().changePage(backward);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_getRimeCandidates(JNIEnv* env, jclass clazz,
                                                  jint start_index,
                                                  jint limit) {
  return rimeCandidateListToJObjectArray(
      env, Rime::Instance().getCandidates(start_index, limit));
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_osfans_trime_core_Rime_getRimeResponse(JNIEnv* env, jclass clazz,
                                                jboolean paging_mode) {
  auto commit = Rime::Instance().commit();
  // the menu is only needed in paging mode, otherwise its candidates would be
  // duplicated by the bulk candidates query below
  auto context = Rime::Instance().context(paging_mode);
  auto status = Rime::Instance().status();
  auto jCommit = JRef(env, rimeCommitToJObject(env, *commit));
  auto jComposition =
      JRef(env, rimeCompositionToJObject(env, context->composition));
  auto jStatus = JRef(env, rimeStatusToJObject(env, *status));
  // keep the local references alive until RimeResponse is constructed below
  jobject jCandidates = nullptr;
  if (paging_mode) {
    // the candidate layout is queried right where the page is built, so the
    // consumer does not need a separate rime option round-trip per key
    auto& rime = Rime::Instance();
    bool is_horizontal_layout =
        rime.getOption("_linear") || rime.getOption("_horizontal");
    jCandidates =
        rimeCandidatesPagedToJObject(env, context->menu, is_horizontal_layout);
  } else {
    auto [size, highlighted, list] = Rime::Instance().getBulkCandidates();
    auto jList =
        JRef<jobjectArray>(env, rimeCandidateListToJObjectArray(env, list));
    jCandidates =
        env->NewObject(GlobalRef->CandidatesBulk, GlobalRef->CandidatesBulkInit,
                       size, highlighted, *jList);
  }
  return rimeResponseToJObject(env, jCommit, jComposition, jCandidates,
                               jStatus);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeRequestCancelCompose(JNIEnv* env,
                                                            jclass clazz) {
  wanwen_guard::requestCancelCompose();
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeResetCancelCompose(JNIEnv* env,
                                                          jclass clazz) {
  wanwen_guard::resetCancelCompose();
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeSetSpatialHint(JNIEnv* env,
                                                      jclass clazz,
                                                      jint position,
                                                      jint alt_char,
                                                      jdouble credibility) {
  wanwen_spatial::setHint(position, alt_char, credibility);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeClearSpatialHint(JNIEnv* env,
                                                        jclass clazz,
                                                        jint position) {
  wanwen_spatial::clearHint(position);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeClearSpatialHints(JNIEnv* env,
                                                         jclass clazz) {
  wanwen_spatial::clearAll();
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeSetPerfProbeEnabled(JNIEnv* env,
                                                           jclass clazz,
                                                           jboolean enabled) {
  wanwen_perf::setEnabled(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeResetPerfProbe(JNIEnv* env,
                                                      jclass clazz) {
  wanwen_perf::reset();
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_osfans_trime_core_Rime_nativeReadPerfProbe(JNIEnv* env,
                                                    jclass clazz) {
  const auto c = wanwen_perf::snapshot();
  jlong values[5] = {
      static_cast<jlong>(c.build_graph_ns),
      static_cast<jlong>(c.tolerance_ns),
      static_cast<jlong>(c.prepare_ns),
      static_cast<jlong>(c.poet_ns),
      static_cast<jlong>(c.compose_calls),
  };
  jlongArray out = env->NewLongArray(5);
  if (out != nullptr) {
    env->SetLongArrayRegion(out, 0, 5, values);
  }
  return out;
}

namespace {
std::unique_ptr<rime::UserDictionary> openSharedUserDict(
    const std::string& dict_name) {
  auto* comp = dynamic_cast<rime::UserDictionaryComponent*>(
      rime::UserDictionary::Require("user_dictionary"));
  if (!comp) return nullptr;
  std::unique_ptr<rime::UserDictionary> ud(comp->Create(dict_name, "userdb"));
  if (!ud) return nullptr;
  if (!ud->loaded() && !ud->Load()) return nullptr;
  return ud;
}

std::string ensureTrailingSpace(const std::string& code) {
  if (code.empty() || code.back() == ' ') return code;
  return code + ' ';
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_Rime_nativeListUserDbEntries(JNIEnv* env,
                                                        jclass clazz,
                                                        jstring jDictName,
                                                        jint limit) {
  if (jDictName == nullptr) return env->NewStringUTF("");
  const char* raw_name = env->GetStringUTFChars(jDictName, nullptr);
  std::string dict_name = raw_name ? raw_name : "";
  if (raw_name) env->ReleaseStringUTFChars(jDictName, raw_name);
  if (dict_name.empty()) return env->NewStringUTF("");
  try {
    auto ud = openSharedUserDict(dict_name);
    if (!ud) return env->NewStringUTF("");
    rime::UserDictEntryIterator iter;
    const size_t cap = limit > 0 ? static_cast<size_t>(limit) : 5000;
    ud->LookupWords(&iter, "", true, cap);
    std::ostringstream oss;
    while (!iter.exhausted()) {
      auto entry = iter.Peek();
      if (entry && entry->commit_count > 0 && !entry->text.empty()) {
        std::string code = entry->custom_code;
        while (!code.empty() && code.back() == ' ') code.pop_back();
        oss << entry->text << '\t' << code << '\t' << entry->commit_count
            << '\n';
      }
      iter.Next();
    }
    return env->NewStringUTF(oss.str().c_str());
  } catch (...) {
    return env->NewStringUTF("");
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_nativeDeleteUserDbEntry(JNIEnv* env,
                                                        jclass clazz,
                                                        jstring jDictName,
                                                        jstring jCode,
                                                        jstring jText) {
  if (!jDictName || !jCode || !jText) return JNI_FALSE;
  const char* c_name = env->GetStringUTFChars(jDictName, nullptr);
  const char* c_code = env->GetStringUTFChars(jCode, nullptr);
  const char* c_text = env->GetStringUTFChars(jText, nullptr);
  std::string dict_name = c_name ? c_name : "";
  std::string code = c_code ? c_code : "";
  std::string text = c_text ? c_text : "";
  if (c_name) env->ReleaseStringUTFChars(jDictName, c_name);
  if (c_code) env->ReleaseStringUTFChars(jCode, c_code);
  if (c_text) env->ReleaseStringUTFChars(jText, c_text);
  if (dict_name.empty() || code.empty() || text.empty()) return JNI_FALSE;
  try {
    auto ud = openSharedUserDict(dict_name);
    if (!ud) return JNI_FALSE;
    rime::DictEntry entry;
    entry.text = text;
    entry.custom_code = ensureTrailingSpace(code);
    return ud->UpdateEntry(entry, -1) ? JNI_TRUE : JNI_FALSE;
  } catch (...) {
    return JNI_FALSE;
  }
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_nativeGetAltSentence(JNIEnv* env, jclass) {
  auto alts = wanwen_alt::getAll();
  jclass strCls = env->FindClass("java/lang/String");
  if (!strCls) return nullptr;
  if (alts.size() < 2) {
    return env->NewObjectArray(0, strCls, nullptr);
  }
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(alts.size()), strCls, nullptr);
  if (!out) return nullptr;
  for (size_t i = 0; i < alts.size(); ++i) {
    jstring s = env->NewStringUTF(alts[i].c_str());
    env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
    env->DeleteLocalRef(s);
  }
  return out;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_osfans_trime_core_Rime_nativeGetGramWinner(JNIEnv* env, jclass) {
  return env->NewStringUTF(wanwen_alt::getGramChanged().c_str());
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_nativeGetInexactTexts(JNIEnv* env, jclass) {
  auto items = wanwen_alt::getCorrections();
  jclass strCls = env->FindClass("java/lang/String");
  if (!strCls) return nullptr;
  if (items.empty()) {
    return env->NewObjectArray(0, strCls, nullptr);
  }
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(items.size()), strCls, nullptr);
  if (!out) return nullptr;
  for (size_t i = 0; i < items.size(); ++i) {
    jstring s = env->NewStringUTF(items[i].c_str());
    env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
    env->DeleteLocalRef(s);
  }
  return out;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_nativeGetPartialTexts(JNIEnv* env, jclass) {
  auto items = wanwen_alt::getPartials();
  jclass strCls = env->FindClass("java/lang/String");
  if (!strCls) return nullptr;
  if (items.empty()) {
    return env->NewObjectArray(0, strCls, nullptr);
  }
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(items.size()), strCls, nullptr);
  if (!out) return nullptr;
  for (size_t i = 0; i < items.size(); ++i) {
    jstring s = env->NewStringUTF(items[i].c_str());
    env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
    env->DeleteLocalRef(s);
  }
  return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_osfans_trime_core_Rime_nativeSyncPrecedingText(JNIEnv* env,
                                                        jclass,
                                                        jstring jText) {
  if (!jText) return;
  Rime::Instance().syncPrecedingText(*CString(env, jText));
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_nativeBoostUserDbEntry(JNIEnv* env,
                                                       jclass clazz,
                                                       jstring jDictName,
                                                       jstring jCode,
                                                       jstring jText,
                                                       jint deltaCommits) {
  if (!jDictName || !jCode || !jText || deltaCommits <= 0) return JNI_FALSE;
  const char* c_name = env->GetStringUTFChars(jDictName, nullptr);
  const char* c_code = env->GetStringUTFChars(jCode, nullptr);
  const char* c_text = env->GetStringUTFChars(jText, nullptr);
  std::string dict_name = c_name ? c_name : "";
  std::string code = c_code ? c_code : "";
  std::string text = c_text ? c_text : "";
  if (c_name) env->ReleaseStringUTFChars(jDictName, c_name);
  if (c_code) env->ReleaseStringUTFChars(jCode, c_code);
  if (c_text) env->ReleaseStringUTFChars(jText, c_text);
  if (dict_name.empty() || code.empty() || text.empty()) return JNI_FALSE;
  try {
    auto ud = openSharedUserDict(dict_name);
    if (!ud) return JNI_FALSE;
    rime::DictEntry entry;
    entry.text = text;
    entry.custom_code = ensureTrailingSpace(code);
    return ud->UpdateEntry(entry, static_cast<int>(deltaCommits)) ? JNI_TRUE
                                                                  : JNI_FALSE;
  } catch (...) {
    return JNI_FALSE;
  }
}
