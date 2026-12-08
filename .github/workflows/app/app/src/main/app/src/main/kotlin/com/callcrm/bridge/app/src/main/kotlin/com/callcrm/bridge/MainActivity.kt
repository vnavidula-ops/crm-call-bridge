package com.callcrm.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.CallLog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var lastCallBanner: TextView
    private lateinit var scopeBanner: TextView
    private val crmUrl = "https://call-and-visit-crm.firebaseapp.com"
    private val permReqCode = 202

    private val branchOptions = listOf("All Branches", "Nawala", "Mount Lavinia")
    private val companyOptions = listOf(
        "All Companies",
        "RNLMLV",
        "Ran Lanka - Nawala (RNL)",
        "JE",
        "CMG",
        "C4G"
    )

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestCallPermissionsIfNeeded()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#070A09"))
        }

        lastCallBanner = TextView(this).apply {
            text = "📞 Last Call: Tap 'Fill Live Call' to load latest call"
            setTextColor(Color.parseColor("#A7F3D0"))
            textSize = 12f
            setPadding(24, 12, 24, 4)
            setBackgroundColor(Color.parseColor("#0E1512"))
        }
        root.addView(lastCallBanner)

        scopeBanner = TextView(this).apply {
            text = getSavedScopeLabel()
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 11.5f
            setPadding(24, 0, 24, 10)
            setBackgroundColor(Color.parseColor("#0E1512"))
        }
        root.addView(scopeBanner)

        val scrollBar = HorizontalScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E1512"))
            setPadding(16, 6, 16, 14)
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnFillCall = makeActionButton("📞 Fill Live Call", "#059669", "#04110C") {
            fillLatestCallIntoLiveForm()
        }
        val btnTodayFollowUp = makeActionButton("📅 Today Follow-Up", "#D97706", "#FFFFFF") {
            fetchAndShowNativeTodayFollowUps()
        }
        val btnWalkIn = makeActionButton("🚶 Walk-In Form", "#0F766E", "#FFFFFF") {
            openDirectWalkInForm()
        }
        val btnCloseInvoice = makeActionButton("💎 Close & Invoice", "#7C3AED", "#FFFFFF") {
            openFullCloseAndInvoiceDialog(null)
        }
        val btnBranchBrand = makeActionButton("🏢 Branch / Brand", "#1D4ED8", "#FFFFFF") {
            showBranchAndCompanyPickerDialog()
        }

        listOf(btnFillCall, btnTodayFollowUp, btnWalkIn, btnCloseInvoice, btnBranchBrand).forEachIndexed { idx, b ->
            if (idx > 0) btnRow.addView(spacerView())
            btnRow.addView(b)
        }

        scrollBar.addView(btnRow)
        root.addView(scrollBar)

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    refreshLastCallLabel()
                    pushSavedScopeToWeb()
                }
            }
            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                try {
                    if (url.startsWith("blob:") || url.startsWith("data:")) {
                        Toast.makeText(this@MainActivity, "PDF generated in Web CRM", Toast.LENGTH_SHORT).show()
                        return@setDownloadListener
                    }
                    val req = DownloadManager.Request(Uri.parse(url)).apply {
                        setMimeType(mimeType)
                        addRequestHeader("User-Agent", userAgent)
                        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                        setTitle(fileName)
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                    }
                    val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    dm.enqueue(req)
                    Toast.makeText(this@MainActivity, "Downloading file...", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
            addJavascriptInterface(NativeBridge(), "AndroidCallBridge")
            loadUrl(crmUrl)
        }
        root.addView(webView)

        setContentView(root)
        refreshLastCallLabel()
    }

    override fun onResume() {
        super.onResume()
        refreshLastCallLabel()
        scopeBanner.text = getSavedScopeLabel()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun getScopePrefs() = getSharedPreferences("crm_staff_scope_prefs", Context.MODE_PRIVATE)

    private fun getSavedBranch(): String =
        getScopePrefs().getString("selected_branch", "All Branches") ?: "All Branches"

    private fun getSavedCompany(): String =
        getScopePrefs().getString("selected_company", "All Companies") ?: "All Companies"

    private fun getSavedScopeLabel(): String {
        val b = getSavedBranch()
        val c = getSavedCompany()
        return "🏢 Saved: $b  |  🏷️ $c  (Auto-remembered)"
    }

    private fun showBranchAndCompanyPickerDialog() {
        val prefs = getScopePrefs()
        val ctx = this

        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 30, 40, 16)
        }

        val lblB = TextView(ctx).apply {
            text = "Select Showroom / Branch (Saved Automatically):"
            setPadding(0, 0, 0, 8)
        }
        val spBranch = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, branchOptions)
            setSelection(branchOptions.indexOf(getSavedBranch()).coerceAtLeast(0))
        }

        val lblC = TextView(ctx).apply {
            text = "Select Company / Brand (Saved Automatically):"
            setPadding(0, 20, 0, 8)
        }
        val spCompany = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, companyOptions)
            setSelection(companyOptions.indexOf(getSavedCompany()).coerceAtLeast(0))
        }

        layout.addView(lblB)
        layout.addView(spBranch)
        layout.addView(lblC)
        layout.addView(spCompany)

        AlertDialog.Builder(ctx)
            .setTitle("🏢 Branch & Brand Selection")
            .setView(layout)
            .setPositiveButton("Save Selection") { _, _ ->
                val chosenBranch = branchOptions[spBranch.selectedItemPosition]
                val chosenCompany = companyOptions[spCompany.selectedItemPosition]
                prefs.edit()
                    .putString("selected_branch", chosenBranch)
                    .putString("selected_company", chosenCompany)
                    .apply()
                scopeBanner.text = getSavedScopeLabel()
                pushSavedScopeToWeb()
                Toast.makeText(ctx, "Saved: $chosenBranch / $chosenCompany", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pushSavedScopeToWeb() {
        val b = JSONObject.quote(getSavedBranch())
        val c = JSONObject.quote(getSavedCompany())
        val js = """
            (function() {
              const br = $b;
              const co = $c;
              const brSel = document.getElementById('entryShowroomSelect');
              if (brSel && br !== 'All Branches') {
                brSel.value = br;
                brSel.dispatchEvent(new Event('change', {bubbles:true}));
              }
              const coSel = document.getElementById('companySelect');
              if (coSel && co !== 'All Companies') {
                for (let i = 0; i < coSel.options.length; i++) {
                  if (coSel.options[i].value === co) {
                    coSel.selectedIndex = i;
                    coSel.dispatchEvent(new Event('change', {bubbles:true}));
                    break;
                  }
                }
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun fetchAndShowNativeTodayFollowUps() {
        val branchFilter = JSONObject.quote(getSavedBranch())
        val companyFilter = JSONObject.quote(getSavedCompany())

        val js = """
            (function() {
              try {
                const d = new Date();
                const todayStr = d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
                const brFilter = $branchFilter;
                const coFilter = $companyFilter;

                let list = [];
                if (typeof appState !== 'undefined' && Array.isArray(appState.records) && appState.records.length) {
                  list = appState.records;
                } else {
                  try {
                    const raw = localStorage.getItem('cv_crm_pro_v4');
                    if (raw) {
                      const p = JSON.parse(raw);
                      if (p && Array.isArray(p.records)) list = p.records;
                    }
                  } catch (e2) {}
                }

                const matched = list.filter(function(r) {
                  if (!r || r.isWalkIn || r.cancelled) return false;
                  if (/closed|visited|wrong|not interested/i.test(r.status || '')) return false;
                  const isAppt = /will come|appointment/i.test((r.callType || '') + ' ' + (r.status || ''));
                  if (!isAppt) return false;
                  const sched = r.apptDate || r.callDate || '';
                  if (sched !== todayStr) return false;

                  let sr = r.showroom || '';
                  if (!sr) {
                    const txt = ((r.branch || '') + ' ' + (r.company || '')).toLowerCase();
                    if (txt.includes('mount lavinia') || txt.includes('mlv')) sr = 'Mount Lavinia';
                    else if (txt.includes('nawala')) sr = 'Nawala';
                  }
                  if (brFilter !== 'All Branches' && sr.toLowerCase() !== brFilter.toLowerCase()) return false;
                  if (coFilter !== 'All Companies' && String(r.company || '').toLowerCase() !== coFilter.toLowerCase()) return false;
                  return true;
                }).map(function(r) {
                  let sr = r.showroom || '';
                  if (!sr) {
                    const txt = ((r.branch || '') + ' ' + (r.company || '')).toLowerCase();
                    if (txt.includes('mount lavinia') || txt.includes('mlv')) sr = 'Mount Lavinia';
                    else if (txt.includes('nawala')) sr = 'Nawala';
                    else sr = 'General';
                  }
                  return {
                    id: r.id || '',
                    name: r.customerName || 'Customer',
                    phone: r.phone || '',
                    showroom: sr,
                    company: r.company || '',
                    location: r.location || '',
                    isWalkIn: Boolean(r.isWalkIn)
                  };
                });

                if (window.AndroidCallBridge && window.AndroidCallBridge.onTodayFollowUpsLoaded) {
                  window.AndroidCallBridge.onTodayFollowUpsLoaded(JSON.stringify(matched));
                }
              } catch (e) {
                if (window.AndroidCallBridge && window.AndroidCallBridge.onTodayFollowUpsLoaded) {
                  window.AndroidCallBridge.onTodayFollowUpsLoaded("[]");
                }
              }
            })();
        """.trimIndent()

        webView.evaluateJavascript(js, null)
    }

    private fun showNativeTodayFollowUpDialog(jsonStr: String) {
        runOnUiThread {
            val arr = try { JSONArray(jsonStr) } catch (_: Exception) { JSONArray() }
            if (arr.length() == 0) {
                AlertDialog.Builder(this)
                    .setTitle("📅 Today Follow-Up Customers")
                    .setMessage("No Today follow-up / appointment customers found for ${getSavedBranch()} / ${getSavedCompany()}.")
                    .setPositiveButton("OK", null)
                    .show()
                return@runOnUiThread
            }

            val scroll = ScrollView(this)
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(28, 20, 28, 24)
            }

            var dialogRef: AlertDialog? = null

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id")
                val name = item.optString("name")
                val phone = item.optString("phone")
                val showroom = item.optString("showroom")
                val company = item.optString("company")
                val location = item.optString("location")

                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.parseColor("#111B17"))
                    setPadding(22, 18, 22, 18)
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, 0, 0, 18)
                    layoutParams = lp
                }

                val tvInfo = TextView(this).apply {
                    text = "👤 $name\n📞 $phone  |  🏢 $showroom ($company)" +
                        if (location.isNotBlank()) "\n📍 $location" else ""
                    setTextColor(Color.parseColor("#ECF6F1"))
                    textSize = 13f
                    setPadding(0, 0, 0, 14)
                }
                card.addView(tvInfo)

                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }

                val btnCall = Button(this).apply {
                    text = "📞 Call"
                    textSize = 11.5f
                    isAllCaps = false
                    setBackgroundColor(Color.parseColor("#059669"))
                    setTextColor(Color.parseColor("#04110C"))
                    setOnClickListener {
                        if (phone.isNotBlank()) {
                            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                        } else {
                            Toast.makeText(context, "No phone number", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                val btnNotInt = Button(this).apply {
                    text = "🚫 Not Interested"
                    textSize = 11.5f
                    isAllCaps = false
                    setBackgroundColor(Color.parseColor("#DC2626"))
                    setTextColor(Color.WHITE)
                    setOnClickListener {
                        markRecordNotInterested(id)
                        dialogRef?.dismiss()
                    }
                }

                val btnClose = Button(this).apply {
                    text = "💎 Close"
                    textSize = 11.5f
                    isAllCaps = false
                    setBackgroundColor(Color.parseColor("#2563EB"))
                    setTextColor(Color.WHITE)
                    setOnClickListener {
                        dialogRef?.dismiss()
                        openFullCloseAndInvoiceDialog(item)
                    }
                }

                actionRow.addView(btnCall)
                actionRow.addView(spacerView())
                actionRow.addView(btnNotInt)
                actionRow.addView(spacerView())
                actionRow.addView(btnClose)

                card.addView(actionRow)
                container.addView(card)
            }

            scroll.addView(container)

            dialogRef = AlertDialog.Builder(this)
                .setTitle("📅 Today Follow-Up (${arr.length()})")
                .setView(scroll)
                .setNegativeButton("Close", null)
                .create()
            dialogRef.show()
        }
    }

    private fun markRecordNotInterested(recordId: String) {
        val qId = JSONObject.quote(recordId)
        val js = """
            (async function() {
              const rec = (typeof appState !== 'undefined' && Array.isArray(appState.records))
                ? appState.records.find(function(x) { return x.id === $qId; }) : null;
              if (rec) {
                rec.status = 'Not Interested';
                rec.callType = 'Not Interested';
                rec.note = (rec.note ? rec.note + ' | ' : '') + 'Not Interested';
                if (typeof persistStateToCloud === 'function') await persistStateToCloud(rec);
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
        Toast.makeText(this, "Marked as Not Interested", Toast.LENGTH_SHORT).show()
    }

    private fun openFullCloseAndInvoiceDialog(prefill: JSONObject?) {
        val ctx = this
        val scroll = ScrollView(ctx)
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 20)
        }

        fun addInput(hint: String, defaultVal: String, inputType: Int = android.text.InputType.TYPE_CLASS_TEXT): EditText {
            val lbl = TextView(ctx).apply {
                text = hint
                textSize = 11.5f
                setPadding(0, 10, 0, 4)
            }
            val et = EditText(ctx).apply {
                this.hint = hint
                setText(defaultVal)
                this.inputType = inputType
            }
            form.addView(lbl)
            form.addView(et)
            return et
        }

        val etName = addInput("Customer Name", prefill?.optString("name") ?: "")
        val etPhone = addInput("Phone Number", prefill?.optString("phone") ?: "", android.text.InputType.TYPE_CLASS_PHONE)
        val etAddress = addInput("Address / Location", prefill?.optString("location") ?: "")
        val etNic = addInput("ID Number (NIC)", "")
        val etArticle = addInput("Article / Item", "Old Gold Jewellery")
        val etWeight = addInput("Weight (Gram)", "", android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val etAmount = addInput("Final Amount (LKR)", "", android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL)

        val lblPay = TextView(ctx).apply {
            text = "Payment Type"
            textSize = 11.5f
            setPadding(0, 10, 0, 4)
        }
        val payTypes = listOf("Bank Transfer", "Cash")
        val spPay = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, payTypes)
        }
        form.addView(lblPay)
        form.addView(spPay)

        val lblSr = TextView(ctx).apply {
            text = "Showroom"
            textSize = 11.5f
            setPadding(0, 10, 0, 4)
        }
        val spSr = Spinner(ctx).apply {
            val srs = listOf("Nawala", "Mount Lavinia")
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, srs)
            val preSr = prefill?.optString("showroom") ?: getSavedBranch()
            val idx = srs.indexOfFirst { it.equals(preSr, ignoreCase = true) }
            if (idx >= 0) setSelection(idx)
        }
        form.addView(lblSr)
        form.addView(spSr)

        scroll.addView(form)

        AlertDialog.Builder(ctx)
            .setTitle("💎 Close Business & Generate Invoice")
            .setView(scroll)
            .setPositiveButton("Save Closed & Open Invoice") { _, _ ->
                val recId = prefill?.optString("id")?.takeIf { it.isNotBlank() } ?: "closed_${System.currentTimeMillis()}"
                val payload = JSONObject().apply {
                    put("id", recId)
                    put("customerName", etName.text.toString().trim())
                    put("phone", etPhone.text.toString().trim())
                    put("location", etAddress.text.toString().trim())
                    put("nic", etNic.text.toString().trim())
                    put("article", etArticle.text.toString().trim())
                    put("weightGrams", etWeight.text.toString().toDoubleOrNull() ?: 0.0)
                    put("dealValue", etAmount.text.toString().toDoubleOrNull() ?: 0.0)
                    put("invoicePayType", spPay.selectedItem.toString())
                    put("showroom", spSr.selectedItem.toString())
                    put("isWalkIn", prefill?.optBoolean("isWalkIn", false) ?: false)
                    put("company", prefill?.optString("company")?.takeIf { it.isNotBlank() } ?: (if (getSavedCompany() != "All Companies") getSavedCompany() else "RNLMLV"))
                }
                saveClosedDealAndOpenInvoiceInWeb(payload)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveClosedDealAndOpenInvoiceInWeb(payload: JSONObject) {
        val qJson = JSONObject.quote(payload.toString())
        val js = """
            (async function() {
              const p = JSON.parse($qJson);
              const d = new Date();
              const todayStr = d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
              let existing = (typeof appState !== 'undefined' && Array.isArray(appState.records))
                ? appState.records.find(function(x) { return x.id === p.id; }) : null;

              const updated = Object.assign({}, existing || {
                id: p.id,
                createdAtMs: Date.now(),
                callDate: todayStr,
                time: (typeof formatTimeNow === 'function') ? formatTimeNow() : '',
                callType: p.isWalkIn ? 'Direct Walk-In' : 'Closed',
                createdById: (typeof currentUser !== 'undefined' && currentUser && currentUser.id) || '',
                createdByName: (typeof currentUser !== 'undefined' && currentUser && currentUser.name) || 'Staff',
                isWalkIn: Boolean(p.isWalkIn)
              }, {
                customerName: p.customerName,
                phone: p.phone,
                location: p.location,
                nic: p.nic,
                article: p.article,
                weightGrams: p.weightGrams,
                dealValue: p.dealValue,
                invoicePayType: p.invoicePayType,
                showroom: p.showroom,
                company: p.company,
                status: 'Closed',
                closedDate: todayStr
              });

              if (typeof appState !== 'undefined' && Array.isArray(appState.records)) {
                if (existing) {
                  appState.records = appState.records.map(function(x) { return x.id === p.id ? updated : x; });
                } else {
                  appState.records.unshift(updated);
                }
              }
              if (typeof persistStateToCloud === 'function') await persistStateToCloud(updated);
              if (typeof openInvoiceModal === 'function') openInvoiceModal(updated.id);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
        Toast.makeText(this, "Closed business saved — opening Invoice", Toast.LENGTH_SHORT).show()
    }

    private fun spacerView() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(12, 1)
    }

    private fun makeActionButton(
        label: String,
        bgHex: String,
        fgHex: String,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor(fgHex))
            setBackgroundColor(Color.parseColor(bgHex))
            setPadding(22, 14, 22, 14)
            setOnClickListener { onClick() }
        }
    }

    private fun requestCallPermissionsIfNeeded() {
        val needed = arrayOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS
        ).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), permReqCode)
        }
    }

    private fun getLatestCallJson(): JSONObject {
        val prefs = getSharedPreferences("crm_last_call_prefs", Context.MODE_PRIVATE)
        var phone = prefs.getString("phone", "") ?: ""
        var name = prefs.getString("name", "") ?: ""
        var duration = prefs.getString("duration", "") ?: ""
        var callType = prefs.getString("callType", "Incoming") ?: "Incoming"

        if (phone.isBlank() && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
            contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                if (c.moveToFirst()) {
                    phone = c.getString(0) ?: ""
                    name = c.getString(1) ?: ""
                    val sec = c.getInt(2)
                    duration = String.format("%02d:%02d", sec / 60, sec % 60)
                    callType = when (c.getInt(3)) {
                        CallLog.Calls.INCOMING_TYPE -> "Incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                        CallLog.Calls.MISSED_TYPE -> "Missed"
                        else -> "Call"
                    }
                }
            }
        }

        return JSONObject().apply {
            put("phone", phone)
            put("name", name)
            put("duration", duration)
            put("callType", callType)
        }
    }

    private fun refreshLastCallLabel() {
        val info = getLatestCallJson()
        val p = info.optString("phone")
        val n = info.optString("name")
        val d = info.optString("duration")
        if (p.isNotBlank() || n.isNotBlank()) {
            lastCallBanner.text = "📞 Latest Call: ${if (n.isNotBlank()) n else "Unknown"} | $p | Dur: $d"
        }
    }

    private fun fillLatestCallIntoLiveForm() {
        val info = getLatestCallJson()
        val phone = JSONObject.quote(info.optString("phone"))
        val name = JSONObject.quote(info.optString("name"))
        val dur = JSONObject.quote(info.optString("duration"))

        val js = """
            (function() {
              if (typeof switchPage === 'function') switchPage('callcenter');
              const p = document.getElementById('phoneInput');
              const n = document.getElementById('customerNameInput');
              const d = document.getElementById('callDurationInput');
              if (p && $phone) { p.value = $phone; p.dispatchEvent(new Event('input', {bubbles:true})); }
              if (n && $name) { n.value = $name; n.dispatchEvent(new Event('input', {bubbles:true})); }
              if (d && $dur)  { d.value = $dur;  d.dispatchEvent(new Event('input', {bubbles:true})); }
              if (n) n.focus();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
        pushSavedScopeToWeb()
        Toast.makeText(this, "Filled Live Call Form", Toast.LENGTH_SHORT).show()
    }

    private fun openDirectWalkInForm() {
        val js = """
            (function() {
              if (typeof switchPage === 'function') switchPage('callcenter');
              const wPop = document.getElementById('walkInPopupModal');
              if (wPop) wPop.classList.add('open');
              if (typeof renderWalkInPopup === 'function') renderWalkInPopup();
              const addBtn = document.getElementById('openAddWalkInFormBtn');
              if (addBtn) addBtn.click();
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
        pushSavedScopeToWeb()
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun getLastCall(): String {
            return getLatestCallJson().toString()
        }

        @JavascriptInterface
        fun onTodayFollowUpsLoaded(jsonStr: String) {
            showNativeTodayFollowUpDialog(jsonStr)
        }
    }
}
