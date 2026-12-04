package com.padkeyext.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.padkeyext.data.db.AppDatabase
import com.padkeyext.ui.theme.PadKeyExtTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Translucent bottom-sheet full-text clipboard editor dialog.
 * Allows typing/deleting/selecting with ChisaKey right underneath (matching native IME editor UX),
 * then writes the edited text straight back into Room DB and returns seamlessly to the host app.
 */
class ClipboardEditActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CLIP_ID = "extra_clip_id"
        const val EXTRA_CLIP_TEXT = "extra_clip_text"
        const val MAX_CHARS = 7000
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clipId = intent.getLongExtra(EXTRA_CLIP_ID, -1L)
        val initialText = intent.getStringExtra(EXTRA_CLIP_TEXT).orEmpty().take(MAX_CHARS)
        if (clipId < 0L) {
            finish()
            return
        }

        setContent {
            PadKeyExtTheme {
                val scope = rememberCoroutineScope()
                var tfv by remember {
                    mutableStateOf(TextFieldValue(initialText, selection = TextRange(initialText.length)))
                }
                val focusRequester = remember { FocusRequester() }
                val scrollState = rememberScrollState()

                LaunchedEffect(Unit) {
                    focusRequester.requestFocus()
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { finish() }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            ),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 10.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp)
                        ) {
                            Text(
                                text = "编辑",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp, max = 260.dp)
                                    .verticalScroll(scrollState)
                            ) {
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = { next ->
                                        if (next.text.length <= MAX_CHARS) {
                                            tfv = next
                                        } else {
                                            val cut = next.text.take(MAX_CHARS)
                                            tfv = next.copy(
                                                text = cut,
                                                selection = TextRange(next.selection.end.coerceAtMost(cut.length))
                                            )
                                        }
                                    },
                                    textStyle = TextStyle(
                                        fontSize = 15.5.sp,
                                        lineHeight = 23.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "${tfv.text.length}/$MAX_CHARS",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.End)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { finish() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "取消",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(Color(0xFF3B82F6), Color(0xFF60A5FA))
                                            )
                                        )
                                        .clickable {
                                            val updated = tfv.text
                                            if (updated.isEmpty()) {
                                                Toast.makeText(this@ClipboardEditActivity, "内容不能为空", Toast.LENGTH_SHORT).show()
                                                return@clickable
                                            }
                                            scope.launch(Dispatchers.IO) {
                                                AppDatabase.getInstance(applicationContext)
                                                    .clipDao()
                                                    .updateTextById(clipId, updated, System.currentTimeMillis())
                                                withContext(Dispatchers.Main) {
                                                    Toast.makeText(this@ClipboardEditActivity, "已保存修改", Toast.LENGTH_SHORT).show()
                                                    finish()
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "确认",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
