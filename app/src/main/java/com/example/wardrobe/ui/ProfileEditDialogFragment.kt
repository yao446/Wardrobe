package com.example.wardrobe.ui

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isNotEmpty
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.ViewModelProvider
import com.example.wardrobe.R
import com.example.wardrobe.data.ProfileStore
import com.example.wardrobe.viewmodel.MyViewModel
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun ImageView.showProfileAvatar(bitmap: Bitmap?) {
    scaleType = ImageView.ScaleType.CENTER_CROP
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
    }
    clipToOutline = true
    if (bitmap == null) setImageResource(R.drawable.my_bow) else setImageBitmap(bitmap)
    foreground = if (bitmap == null) null else GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setStroke(resources.displayMetrics.density.toInt().coerceAtLeast(1), WardrobeUi.border)
    }
}

class ProfileEditDialogFragment : DialogFragment() {
    companion object {
        const val TAG = "profile_editor"
        private const val NAME_LIMIT = 32
        private const val SIGNATURE_LIMIT = 120
    }

    private val model by lazy { ViewModelProvider(requireParentFragment())[MyViewModel::class.java] }
    private val draft by lazy { ViewModelProvider(this)[ImageCropDialogFragment.AvatarDraft::class.java] }
    private data class Form(val avatar: ImageView, val change: Button, val name: EditText,
        val signature: EditText, val reset: Button, val save: Button)
    private var form: Form? = null
    private var popup: Dialog? = null
    private var defaultAvatar = false
    private var ready = false
    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) crop(uri)
    }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { image ->
        if (image != null) {
            draft.camera = image
            crop(null)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?) = ComponentDialog(requireContext()).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(false)
        onBackPressedDispatcher.addCallback(this@ProfileEditDialogFragment) { requestClose() }
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawable(requireContext().getColor(R.color.wardrobe_background).toDrawable())
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.getInsetsController(this, decorView).isAppearanceLightStatusBars = true
        }
        view?.let { ViewCompat.requestApplyInsets(it) }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
                v.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                insets
            }
        }
        val top = FrameLayout(context).apply {
            setPadding(dp(12), 0, dp(12), 0)
            setBackgroundColor(Color.WHITE)
        }
        val heading = LinearLayout(context)
        WardrobeUi.header(heading, "编辑资料", onBack = ::requestClose)
        top.addView(heading, FrameLayout.LayoutParams(-1, -2))
        val save = action("保存") { submit() }
        top.addView(save, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        val scroll = ScrollView(context)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(WardrobeUi.soft, context.getColor(R.color.wardrobe_background)))
        }
        scroll.addView(body)
        val portrait = FrameLayout(context)
        portrait.addView(AppCompatImageView(context).apply {
            setImageResource(R.drawable.my_ribbon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(158), dp(44), Gravity.TOP or Gravity.END))
        val avatar = AppCompatImageView(context).apply {
            contentDescription = "更换头像"; isFocusable = true
            setOnClickListener { chooseAvatar() }
        }
        portrait.addView(avatar, FrameLayout.LayoutParams(dp(100), dp(100), Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(34)
        })
        body.addView(portrait, LinearLayout.LayoutParams(-1, -2))
        val change = action("更换头像") { chooseAvatar() }
        WardrobeUi.buttonIcon(change, R.drawable.ic_camera)
        body.addView(change, LinearLayout.LayoutParams(-2, -2))

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(18))
            WardrobeUi.surface(this)
        }
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        fun field(label: String, placeholder: String): EditText {
            val input = EditText(context).apply {
                id = View.generateViewId()
                isSaveEnabled = false
                WardrobeUi.styleInput(this)
                hint = placeholder
            }
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(context).apply {
                text = label; textSize = 15f; labelFor = input.id
                WardrobeUi.styleText(this, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val counter = TextView(context).apply { textSize = 12f; setTextColor(WardrobeUi.muted) }
            row.addView(counter, LinearLayout.LayoutParams(-2, -2))
            input.doAfterTextChanged {
                val limit = input.filters.firstOrNull() as? InputFilter.LengthFilter ?: return@doAfterTextChanged
                val count = "${input.length()} / ${limit.max}"
                counter.text = count
            }
            card.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                if (card.isNotEmpty()) topMargin = dp(18)
                bottomMargin = dp(8)
            })
            card.addView(input, LinearLayout.LayoutParams(-1, -2))
            return input
        }
        val name = field("昵称", "给你的衣橱起个名字").apply {
            isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_NEXT
        }
        val signature = field("个性签名", ProfileStore.DEFAULT_SIGNATURE).apply {
            minLines = 2; maxLines = 4
            gravity = Gravity.START or Gravity.TOP
        }
        val reset = action("恢复默认资料") { confirmReset() }
        body.addView(reset, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18) })
        form = Form(avatar, change, name, signature, reset, save)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val fields = form ?: return
        defaultAvatar = savedInstanceState?.getBoolean("defaultAvatar") ?: false
        fun bind() {
            val page = model.page.value
            if (!ready && page != null && model.profile.value != null) {
                val name = MyViewModel.nicknameText(page.nickname)
                // A nickname saved before the editor had a limit must remain intact.
                fields.name.filters = arrayOf(InputFilter.LengthFilter(maxOf(NAME_LIMIT, name.length)))
                fields.name.setText(savedInstanceState?.getString("name") ?: name)
                fields.signature.filters = arrayOf(InputFilter.LengthFilter(SIGNATURE_LIMIT))
                fields.signature.setText(savedInstanceState?.getString("signature") ?: model.profile.value?.signature)
                if (savedInstanceState?.getBoolean("cropped") == true && draft.cropped == null) {
                    message("未保存的头像已过期，请重新选择")
                }
                ready = true
                refreshAvatar()
            }
            val enabled = ready && model.savingProfile.value != true
            listOf(fields.name, fields.signature, fields.avatar, fields.change, fields.reset, fields.save)
                .forEach { it.isEnabled = enabled }
            fields.save.text = if (model.savingProfile.value == true) "保存中" else "保存"
        }
        childFragmentManager.setFragmentResultListener(ImageCropDialogFragment.AVATAR_RESULT_KEY, viewLifecycleOwner) { _, _ ->
            defaultAvatar = false
            refreshAvatar()
        }
        model.page.observe(viewLifecycleOwner) { bind() }
        model.profile.observe(viewLifecycleOwner) { bind() }
        model.savingProfile.observe(viewLifecycleOwner) { bind() }
        bind()
    }

    private fun avatar() = if (defaultAvatar) null else draft.cropped ?: model.profile.value?.avatar
    private fun refreshAvatar() { form?.avatar?.showProfileAvatar(avatar()) }

    private fun chooseAvatar() {
        if (!ready || model.savingProfile.value == true || popup?.isShowing == true) return
        val sheet = BottomSheetDialog(requireContext())
        val panel = WardrobeUi.dialogContent(requireContext())
        WardrobeUi.dialogTitle(panel, "更换头像")
        fun option(label: String, icon: Int, block: () -> Unit) {
            val button = WardrobeUi.dialogButton(panel, label, "text") {
                sheet.dismiss()
                try { block() }
                catch (_: ActivityNotFoundException) { message("当前设备没有可用的应用") }
                catch (_: SecurityException) { message("无法打开，请检查系统权限") }
            }
            WardrobeUi.buttonIcon(button, icon)
            button.minHeight = dp(48); button.minimumHeight = dp(48)
        }
        option("从相册选择", R.drawable.ic_image_upload) { pick.launch("image/*") }
        option("拍照", R.drawable.ic_camera) { camera.launch(null) }
        if (avatar() != null) option("恢复默认头像", R.drawable.ic_scene_bow) {
            draft.cropped = null
            defaultAvatar = true
            refreshAvatar()
        }
        WardrobeUi.dialogButton(panel, "取消") { sheet.dismiss() }
        sheet.setContentView(panel)
        popup = sheet
        sheet.show()
    }

    private fun crop(uri: Uri?) {
        if (childFragmentManager.isStateSaved || childFragmentManager.findFragmentByTag("avatar_crop") != null) return
        ImageCropDialogFragment.forAvatar(uri).show(childFragmentManager, "avatar_crop")
    }

    private fun confirmReset() {
        if (popup?.isShowing == true) return
        popup = MaterialAlertDialogBuilder(requireContext())
            .setTitle("恢复默认资料？")
            .setMessage("将换回蝴蝶结头像、默认昵称和原来的签名。点击保存后生效。")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ ->
                draft.cropped = null
                defaultAvatar = true
                refreshAvatar()
                form?.name?.setText(MyViewModel.DEFAULT_NICKNAME)
                form?.signature?.setText(ProfileStore.DEFAULT_SIGNATURE)
            }.show()
    }

    private fun hasChanges(fields: Form): Boolean {
        val current = model.profile.value ?: return false
        return fields.name.text.toString().trim() != MyViewModel.nicknameText(model.page.value?.nickname.orEmpty()) ||
            MyViewModel.signatureText(fields.signature.text.toString()) != current.signature || avatar() !== current.avatar
    }

    private fun submit() {
        val fields = form ?: return
        if (!ready || model.savingProfile.value == true) return
        val name = fields.name.text.toString().trim()
        if (name.isEmpty()) {
            fields.name.error = "请输入昵称"; fields.name.requestFocus()
            return
        }
        if (!hasChanges(fields)) { dismiss(); return }
        model.saveProfile(name, ProfileStore.Details(fields.signature.text.toString(), avatar()))
    }

    private fun requestClose() {
        if (model.savingProfile.value == true || popup?.isShowing == true) return
        if (!ready || form?.let(::hasChanges) != true) { dismiss(); return }
        popup = MaterialAlertDialogBuilder(requireContext()).setTitle("放弃本次修改？")
            .setMessage("头像、昵称和签名将保留上次保存的内容。")
            .setNegativeButton("继续编辑", null)
            .setPositiveButton("放弃修改") { _, _ -> dismiss() }.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!ready) return
        form?.let {
            // Keep unusually long legacy names out of the system state bundle.
            if (it.name.length() <= 8192) {
                outState.putString("name", it.name.text.toString())
            }
            outState.putString("signature", it.signature.text.toString())
        }
        outState.putBoolean("defaultAvatar", defaultAvatar)
        outState.putBoolean("cropped", draft.cropped != null)
    }

    override fun onDestroyView() {
        popup?.dismiss(); popup = null
        form = null; ready = false
        super.onDestroyView()
    }

    private fun action(label: String, block: () -> Unit) = Button(requireContext()).apply {
        WardrobeUi.styleButton(this, "text"); text = label
        setOnClickListener { block() }
    }
    private fun message(text: String) = Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (resources.displayMetrics.density * value + 0.5f).toInt()
}
