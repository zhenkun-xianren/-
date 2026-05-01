#ifndef __LCD_MENU_H
#define __LCD_MENU_H

#include "lcd.h"

typedef struct MENU_ITEM MENU_ITEM;


struct COOPR{
    uint16_t x;
    uint16_t y;
};

struct MENU_ITEM
{
    const char *findname;             // 查找名称
    const char name[20];              // 显示名称
    void (*action)(void*param);       // 叶子菜单回调
    MENU_ITEM *parent;                // 父菜单
    MENU_ITEM *child;                 // 子菜单
    MENU_ITEM *next;                  // 下一个兄弟
    MENU_ITEM *prev;                  // 上一个兄弟
};

/* 按键定义 */
typedef enum {
    MENU_KEY_UP = 0,
    MENU_KEY_DOWN,
    MENU_KEY_OK,
    MENU_KEY_BACK,
} MENU_KEY;

/* 菜单运行状态 */
typedef struct {
    MENU_ITEM *parent;     // 当前父菜单
    MENU_ITEM *selected;    // 当前选中项
    MENU_ITEM *top;         // 当前屏幕显示的第一项
    struct COOPR cur_coopr;
    MENU_ITEM *showtop;         // 当前屏幕显示的第一项
} MENU_STATE;



#define MENU_START_X      8
#define MENU_START_Y      20
#define MENU_LINE_HEIGHT  22
#define MENU_MAX_LINES    6

#define MENU_BOX_RADIUS   4
#define MENU_BOX_THICK    2
#define MENU_BOX_COLOR    0xF800   // 红色

void lcd_Menu_init(void);
void lcd_menu_show(MENU_ITEM *menu);
void Get_Input_Value(void);
void LCD_ShowTask(void *param);
void Store_FR_Info(void *param);
void Change_FR_flag(void *param);
void Delete_FR_ALL(void *param);
#endif
