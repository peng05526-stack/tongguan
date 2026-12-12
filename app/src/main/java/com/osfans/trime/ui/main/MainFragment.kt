/*
 * 彤管（本 fork 修改，非上游原样）
 *
 * 已修改：2026-12-11
 * 上游：https://github.com/osfans/trime （GPL-3.0-or-later）
 * 本 fork：https://github.com/peng05526-stack/tongguan-rime
 * 修改内容见仓库根目录 MODIFICATIONS.md
 */
/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.main.YushuModelsActivity
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.navigateWithAnim

class MainFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()

    override fun onStart() {
        super.onStart()
        viewModel.enableTopOptionsMenu()
    }

    override fun onStop() {
        super.onStop()
        viewModel.disableTopOptionsMenu()
    }

    /** 无说明文字的跳转项（保留给不想写说明的地方） */
    private fun PreferenceGroup.addDestinationPreference(
        @StringRes title: Int,
        @DrawableRes icon: Int,
        route: NavigationRoute,
    ) {
        addPreference(title, icon = icon) {
            findNavController().navigateWithAnim(route)
        }
    }

    /** 带灰色说明的跳转项 */
    private fun PreferenceGroup.addDestinationPreference(
        @StringRes title: Int,
        @StringRes summary: Int,
        @DrawableRes icon: Int,
        route: NavigationRoute,
    ) {
        addPreference(title, summary, icon) {
            findNavController().navigateWithAnim(route)
        }
    }

    /** 用内置 WebView 打开一个网址（网页不能跳出去，芃羽 2026-12-12 明确要求） */
    private fun PreferenceGroup.addWebPreference(
        @StringRes title: Int,
        @StringRes summary: Int,
        @DrawableRes icon: Int,
        url: String,
        pageTitle: String,
    ) {
        addPreference(title, summary, icon) {
            startActivity(
                android.content.Intent(requireContext(), YushuMarketActivity::class.java)
                    .putExtra(YushuMarketActivity.EXTRA_URL, url)
                    .putExtra(YushuMarketActivity.EXTRA_TITLE, pageTitle),
            )
        }
    }

    /** 空标题分类 = 一条分隔线（视觉上把设置分成几段） */
    private fun PreferenceScreen.divider() {
        addCategory("") {
            isIconSpaceReserved = false
        }
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            // ═════════ 第一段：输入方案与词典 ═════════
            // 2026-12-11 合并：原来「输入方案」和「用户词典」是两个平级入口，
            // 里面常常都是空的，看着像坏了。合成一个入口，内部两个页签。
            addDestinationPreference(
                R.string.scheme_and_dict,
                R.string.scheme_and_dict_summary,
                R.drawable.ic_round_view_list_24,
                NavigationRoute.SchemeAndDict,
            )

            divider()

            // ═════════ 第二段：两个站 ═════════
            addWebPreference(
                R.string.yushu_market,
                R.string.yushu_market_summary,
                R.drawable.ic_baseline_link_24,
                YushuMarketActivity.MARKET_URL,
                "媎文",
            )
            addWebPreference(
                R.string.yushu_review,
                R.string.yushu_review_summary,
                R.drawable.ic_baseline_edit_24,
                YushuMarketActivity.REVIEW_URL,
                "用字复议",
            )
            // 2026-12-11：词表两项挪到复议下面 —— 复议定案的结果就是统一词表，
            // 放一起才看得出前后关系。
            addPreference(
                R.string.yushu_nvbenwei,
                R.string.yushu_nvbenwei_summary,
                R.drawable.ic_baseline_sync_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuNvBenweiActivity::class.java),
                )
            }
            addPreference(
                R.string.yushu_my_dict,
                R.string.yushu_my_dict_summary,
                R.drawable.ic_baseline_book_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuMyDictActivity::class.java),
                )
            }

            // 输入日报：今日字数 / 7 天走势 / 累计 / 今日热词
            addPreference(
                R.string.yushu_daily,
                R.string.yushu_daily_summary,
                R.drawable.ic_baseline_insights_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuDailyActivity::class.java),
                )
            }
            // 输入字数榜：每日冲榜
            addPreference(
                R.string.yushu_rank,
                R.string.yushu_rank_summary,
                R.drawable.ic_baseline_leaderboard_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuRankActivity::class.java),
                )
            }

            // 皮肤：换键盘配色（芃羽 2026-12-13 要求放在排行榜下面）
            addPreference(
                R.string.yushu_skin,
                R.string.yushu_skin_summary,
                R.drawable.ic_baseline_palette_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuSkinActivity::class.java),
                )
            }

            divider()

            // ═════════ 第三段：语音模型 ═════════
            addPreference(
                R.string.yushu_local_model,
                R.string.yushu_local_model_summary,
                R.drawable.ic_baseline_dock_to_bottom_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuModelsActivity::class.java),
                )
            }
            addPreference(
                R.string.yushu_cloud_model,
                R.string.yushu_cloud_model_summary,
                R.drawable.ic_baseline_sync_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuCloudActivity::class.java),
                )
            }

            // 语音识别引擎：三选一（芃羽 2026-12-13 要求放进设置页）
            // 本地最快 / 公共池可能排队 / 自己的 Key 不限次
            run {
                val modes =
                    arrayOf(
                        com.osfans.trime.voice.VoicePrefs::class.java,
                    )
                val labels =
                    arrayOf(
                        getString(R.string.yushu_engine_local),
                        getString(R.string.yushu_engine_pool),
                        getString(R.string.yushu_engine_own),
                    )
                val values = arrayOf("local", "pool", "own")
                val cur = com.osfans.trime.voice.VoicePrefs.engineMode
                val curIdx = values.indexOf(cur).coerceAtLeast(0)
                addPreference(
                    R.string.yushu_engine_mode,
                    labels[curIdx],
                    R.drawable.ic_baseline_record_voice_over_24,
                ) {
                    androidx.appcompat.app.AlertDialog
                        .Builder(requireContext())
                        .setTitle(R.string.yushu_engine_mode)
                        .setSingleChoiceItems(labels, curIdx) { d, which ->
                            com.osfans.trime.voice.VoicePrefs.engineMode = values[which]
                            d.dismiss()
                            // 重建设置页让摘要刷新
                            (activity as? androidx.appcompat.app.AppCompatActivity)
                                ?.recreate()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }

            // 彤管：进阶项。默认不配也能用，所以说明里先讲「一般不用填」
            addPreference(
                R.string.yushu_server,
                R.string.yushu_server_summary,
                R.drawable.ic_baseline_link_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuServerActivity::class.java),
                )
            }
            addPreference(
                R.string.yushu_perf,
                R.string.yushu_perf_summary,
                R.drawable.ic_baseline_sync_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuPerfActivity::class.java),
                )
            }
            addPreference(
                R.string.yushu_update,
                R.string.yushu_update_summary,
                R.drawable.ic_baseline_sync_24,
            ) {
                startActivity(
                    android.content.Intent(requireContext(), YushuUpdateActivity::class.java),
                )
            }

            divider()

            // ═════════ 第四段：其余设置 ═════════
            addDestinationPreference(
                R.string.profile,
                R.string.profile_summary,
                R.drawable.ic_baseline_snippet_folder_24,
                NavigationRoute.Profile,
            )
            addDestinationPreference(
                R.string.general,
                R.string.general_summary,
                R.drawable.ic_baseline_tune_24,
                NavigationRoute.General,
            )
            addDestinationPreference(
                R.string.virtual_keyboard,
                R.string.virtual_keyboard_summary,
                R.drawable.ic_baseline_keyboard_24,
                NavigationRoute.VirtualKeyboard,
            )
            addDestinationPreference(
                R.string.candidates_window,
                R.string.candidates_window_summary,
                R.drawable.ic_baseline_list_alt_24,
                NavigationRoute.CandidatesWindow,
            )
            addDestinationPreference(
                R.string.theme,
                R.string.theme_summary,
                R.drawable.ic_baseline_color_lens_24,
                NavigationRoute.Theme,
            )
            addDestinationPreference(
                R.string.clipboard,
                R.string.clipboard_summary,
                R.drawable.ic_clipboard_24,
                NavigationRoute.Clipboard,
            )
            addDestinationPreference(
                R.string.advanced,
                R.string.advanced_summary,
                R.drawable.ic_baseline_more_horiz_24,
                NavigationRoute.Advanced,
            )
        }
    }
}
