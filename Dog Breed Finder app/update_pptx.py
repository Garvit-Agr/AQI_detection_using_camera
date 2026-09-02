from pptx import Presentation
from pptx.util import Inches, Pt

prs = Presentation('Part5_Documentation_and_Reports/ESW/ESW_Lab2_Filled.pptx')

# We'll just take the layout of the last slide (Slide 4, index 3 or 4) to ensure it works
layout = prs.slides[4].slide_layout
new_slide = prs.slides.add_slide(layout)

# Find shapes to write into
title_shape = None
body_shape = None

for shape in new_slide.placeholders:
    if shape.name.startswith("Title"):
        title_shape = shape
    elif shape.name.startswith("Text"):
        body_shape = shape

if title_shape:
    title_shape.text = "What We Built on the QIDK Board"

if body_shape:
    tf = body_shape.text_frame
    tf.clear()

    p = tf.add_paragraph()
    p.text = "We transformed a standard AI model into a fully standalone, edge-computing Android App."
    p.font.bold = True
    p.font.size = Pt(20)

    bullets = [
        "From Scratch to Edge: We custom-compiled our AI model specifically for Qualcomm's hardware, meaning it runs entirely on the device with zero cloud dependencies.",
        "Prioritizing Accuracy: After hardware testing, we chose to run our model on the Snapdragon CPU rather than the NPU, as it guaranteed much more reliable and accurate predictions.",
        "Building a Real App: Instead of using clunky engineering tools, we built a clean, consumer-grade Android App that anyone can use.",
        "Real-World Testing: We integrated the phone's native gallery, allowing us to select actual photos and test the AI in real-time.",
        "A Visual Dashboard: We created a premium web dashboard that runs directly on the board's screen to beautifully visualize the AI's predictions."
    ]

    for text in bullets:
        p = tf.add_paragraph()
        p.text = text
        p.level = 1
        p.font.size = Pt(16)
else:
    # If no body placeholder, create a textbox
    txBox = new_slide.shapes.add_textbox(Inches(1), Inches(2), Inches(8), Inches(5))
    tf = txBox.text_frame
    
    p = tf.add_paragraph()
    p.text = "We transformed a standard AI model into a fully standalone, edge-computing Android App."
    p.font.bold = True
    p.font.size = Pt(20)

    bullets = [
        "From Scratch to Edge: We custom-compiled our AI model specifically for Qualcomm's hardware, meaning it runs entirely on the device with zero cloud dependencies.",
        "Prioritizing Accuracy: After hardware testing, we chose to run our model on the Snapdragon CPU rather than the NPU, as it guaranteed much more reliable and accurate predictions.",
        "Building a Real App: Instead of using clunky engineering tools, we built a clean, consumer-grade Android App that anyone can use.",
        "Real-World Testing: We integrated the phone's native gallery, allowing us to select actual photos and test the AI in real-time.",
        "A Visual Dashboard: We created a premium web dashboard that runs directly on the board's screen to beautifully visualize the AI's predictions."
    ]

    for text in bullets:
        p = tf.add_paragraph()
        p.text = text
        p.level = 1
        p.font.size = Pt(16)

prs.save('Part5_Documentation_and_Reports/ESW/ESW_Lab2_Final_Implementation.pptx')
print("Successfully generated ESW_Lab2_Final_Implementation.pptx")
