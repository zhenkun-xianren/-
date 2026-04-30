#include "lcd_ui.h"
#include "lcd.h"

/**
 * @brief 绘制一个像素点
 * 
 * @param 1 像素点X坐标 
 * @param 2 像素点y坐标
 * @param 3 像素点颜色
 * @return 无 
 */
static void LCD_PutPixel(uint16_t x, uint16_t y, uint16_t color)
{
    LCD_DrawPoint(x, y, color);
}

static void LCD_WriteData16(uint16_t data)
{
    LCD_WR_DATA(data);
}

static void LCD_DrawCircle_Quarter(uint16_t cx,uint16_t cy,uint16_t r,uint8_t quadrant,uint16_t color)
{
    int x = 0;
    int y = r;
    int d = 3 - 2 * r;

    while (x <= y)
    {
        switch (quadrant)
        {
        case 0: // 左上
            LCD_PutPixel(cx - x, cy - y, color);
            LCD_PutPixel(cx - y, cy - x, color);
            break;

        case 1: // 右上
            LCD_PutPixel(cx + x, cy - y, color);
            LCD_PutPixel(cx + y, cy - x, color);
            break;

        case 2: // 左下
            LCD_PutPixel(cx - y, cy + x, color);
            LCD_PutPixel(cx - x, cy + y, color);
            break;

        case 3: // 右下
            LCD_PutPixel(cx + x, cy + y, color);
            LCD_PutPixel(cx + y, cy + x, color);
            break;
        }

        if (d < 0)
        {
            d += 4 * x + 6;
        }
        else
        {
            d += 4 * (x - y) + 10;
            y--;
        }
        x++;
    }
}


/**
 * @brief 绘制一个带圆角的矩形
 * 
 * @param 5 圆角角度 
 * @param 6 线宽 
 * @return 无 
 */
void LCD_DrawRoundRect(uint16_t x,uint16_t y,uint16_t width,uint16_t height,uint16_t radius,uint8_t thickness,uint16_t color)
{
    uint8_t t;

    if (thickness == 0)
        return;

    /* 基本合法性保护 */
    if (width < 2 || height < 2)
        return;

    if (thickness > width / 2)
        thickness = width / 2;
    if (thickness > height / 2)
        thickness = height / 2;

    for (t = 0; t < thickness; t++)
    {
        uint16_t r = (radius > t) ? (radius - t) : 0;
        uint16_t w = width  - 2 * t;
        uint16_t h = height - 2 * t;

        if (w < 2 || h < 2)
            break;

        /* ---------- 直线部分 ---------- */

        /* 上边 */
        LCD_Address_Set(x + t + r, y + t,
                        x + t + w - r - 1, y + t);
        for (uint16_t i = 0; i < w - 2 * r; i++)
            LCD_WriteData16(color);

        /* 下边 */
        LCD_Address_Set(x + t + r, y + t + h - 1,
                        x + t + w - r - 1, y + t + h - 1);
        for (uint16_t i = 0; i < w - 2 * r; i++)
            LCD_WriteData16(color);

        /* 左边 */
        LCD_Address_Set(x + t, y + t + r,
                        x + t, y + t + h - r - 1);
        for (uint16_t i = 0; i < h - 2 * r; i++)
            LCD_WriteData16(color);

        /* 右边 */
        LCD_Address_Set(x + t + w - 1, y + t + r,
                        x + t + w - 1, y + t + h - r - 1);
        for (uint16_t i = 0; i < h - 2 * r; i++)
            LCD_WriteData16(color);

        /* ---------- 圆角部分 ---------- */

        if (r > 0)
        {
            LCD_DrawCircle_Quarter(x + t + r,         y + t + r,         r, 0, color); // 左上
            LCD_DrawCircle_Quarter(x + t + w - r - 1, y + t + r,         r, 1, color); // 右上
            LCD_DrawCircle_Quarter(x + t + r,         y + t + h - r - 1, r, 2, color); // 左下
            LCD_DrawCircle_Quarter(x + t + w - r - 1,
                                    y + t + h - r - 1,
                                    r, 3, color); // 右下
        }
    }
}





