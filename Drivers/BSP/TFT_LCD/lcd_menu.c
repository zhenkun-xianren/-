#include "lcd_menu.h"
#include "lcd.h"
#include "malloc.h"
#include "string.h"
#include "stdio.h"
#include "lcd_ui.h"
#include "key.h"

/********************************************************用户头文件区开始********************************************************/

#include "function.h"
#include "W25Q64.h"
#include "esp_01s.h"
#include "mq-xxx.h"
#include "sht30.h"
/********************************************************用户头文件区结束********************************************************/

#ifdef OS_FREERTOS
#include "freertos.h"
#include "task.h"
#include "queue.h"
#endif

#define LCD_WIDTH   LCD_W
#define LCD_HEIGHT  LCD_H    
#define LCD_FONT    16
#define LCD_FONT_W  20
#define LCD_INTERVAL ((LCD_H%LCD_FONT_W)/2)

static int8_t symbol = 1;

MENU_ITEM *menu_root;
MENU_STATE menu_state;

extern uint8_t Key_State[];

/********************************************************用户函数区开始********************************************************/




/********************************************************用户函数区结束********************************************************/


/********************************************************系统函数区开始********************************************************/
/**
 * @brief 创建节点
 * 
 * @param 1 节点名字
 * @param 2 回调
 * @return 创建的节点
 */
static MENU_ITEM *lcd_menu_create(const char *name,
                              void (*action)(void*),const char *findname)
{
    MENU_ITEM *m = (MENU_ITEM *)ram_malloc(sizeof(MENU_ITEM));
    if (!m) return NULL;

    memset(m, 0, sizeof(MENU_ITEM));
	strncpy((char*)m->name,name,strlen(name)+1);
    m->action = action;
    m->findname = findname;

    return m;
}


/**
 * @brief LCD创建兄弟节点
 * 
 * @param 1 兄弟节点
 * @param 2 名称
 * @param 3 回调
 * @param 4 回调参数
 * @return 创建的节点
 */
static MENU_ITEM* lcd_lcd_menu_create_brother( MENU_ITEM *brother,const char *name, void (*action)(void*param), const char *findname)
{
    if (!brother) return NULL;
    MENU_ITEM *myself;

    /*变量创建*/
    myself = lcd_menu_create(name, action,findname);
    if (!myself) return NULL;
    
    /*构建连接关系*/
    myself->parent = brother->parent;
    myself->prev = brother;
    if(brother->next != NULL)
    {
        myself->next = brother->next;
        brother->next->prev = myself;
    }
    else{
        myself->next = NULL;
    }

    brother->next = myself;
    
    return myself;
}

/**
 * @brief LCD创建子节点
 * 
 * @param 1 父亲节点
 * @param 2 名称
 * @param 3 回调
 * @param 4 回调参数
 * @return 创建的节点
 */
static MENU_ITEM * lcd_lcd_menu_create_child(MENU_ITEM *parent, const char *name,void (*action)(void *param),const char *findname)
{
    if (!parent) return NULL;

    MENU_ITEM *node  = lcd_menu_create(name, action,findname);
    if (!node) return NULL;

    node->parent = parent;
    if (!parent->child) {
        parent->child = node;
    } else {
        MENU_ITEM *p = parent->child;
        while (p->next)
            p = p->next;

        p->next = node;
        node->prev = p;
    }
    return node;
}

/**
 * @brief 获得当前节点的兄弟节点的数量
 * 
 * @param 1 节点
 * @return 兄弟节点数量
 */
static uint8_t LCD_Get_BrotherCount(MENU_ITEM *node)
{
    if(node == NULL)
        return 0;
    MENU_ITEM *cur_node = node;
    uint8_t count = 0;
    while (cur_node->prev){
        cur_node = cur_node->prev;
    }
    while (cur_node){
        count++;
        cur_node = cur_node->next;
    }
    return count;
}
/**
 * @brief 获得第一个兄弟节点
 * 
 * @param 1 节点
 * @return 第一个兄弟节点
 */
static MENU_ITEM * LCD_Get_TopNode(MENU_ITEM *node)
{
    MENU_ITEM *cur_node = node;
    while (cur_node->prev)
    {
        cur_node = cur_node->prev;
    }
    return cur_node;
}
/**
 * @brief 获得最后一个兄弟节点
 * 
 * @param 1 节点
 * @return 最后一个兄弟节点
 */
static MENU_ITEM * LCD_Get_EndNode(MENU_ITEM *node)
{
    MENU_ITEM *cur_node = node;
    while (cur_node->next){
        cur_node = cur_node->next;
    }
    return cur_node;
}

/**
 * @brief 清除上一个节点的矩形
 * 
 * @param 1 要清除的对象
 * @param 2 x坐标
 * @param 3 y坐标
 * @return  无
 */
static void Menu_Draw_Clear(MENU_ITEM *menu,uint8_t x,uint8_t y)
{
    if (!menu) return;

    uint16_t w = strlen(menu->name) * LCD_FONT / 2 + 4; // 额外 padding 2px
    uint16_t h = LCD_FONT_W;
    LCD_DrawRoundRect(x, y, w, h, 3, 1, BG_COLOR);
}
/**
 * @brief 添加文本框
 * 
 * @param 1 要添加的对象
 * @param 2 x坐标
 * @param 3 y坐标
 * 
 * @return 无
 */
static void Menu_Draw_Select(MENU_ITEM *menu,uint8_t x,uint8_t y)
{
    if (!menu) return;
    uint16_t w = strlen(menu->name) * LCD_FONT / 2 + 4; // 额外 padding 2px
    uint16_t h = LCD_FONT_W;
    LCD_DrawRoundRect(x, y, w, h, 3, 1, RED);
}

/**
 * @brief jip到下一个选项
 * 
 * @param 1 无 
 * @return 无
 */
static void LCD_Menu_Access_NextOpation()
{
    Menu_Draw_Clear(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
    // 获取下一个节点
    if(menu_state.selected->next != NULL)
	{
	    menu_state.selected = menu_state.selected->next;
        menu_state.cur_coopr.y += LCD_FONT_W;
	}
    else if(LCD_Get_BrotherCount(menu_state.selected) > (LCD_H / LCD_FONT_W))
	{
		 menu_state.selected = menu_state.top;
         menu_state.cur_coopr.y += LCD_FONT_W;
	}		
    else{
        menu_state.selected = LCD_Get_TopNode(menu_state.selected);
        menu_state.cur_coopr.y = LCD_INTERVAL;
    }

    if(menu_state.cur_coopr.y >= LCD_H-LCD_INTERVAL)
    {
        menu_state.cur_coopr.y = LCD_H - LCD_FONT_W - LCD_INTERVAL;
        menu_state.showtop = menu_state.showtop->next;
        if(menu_state.showtop == NULL)
            menu_state.showtop = LCD_Get_TopNode(menu_state.selected);
        lcd_menu_show(menu_state.showtop);
    }
    Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
}

/**
 * @brief jip到上一个选项
 * 
 * @param 1 无 
 * @return 无
 */
static void LCD_Menu_Access_PrevOpation()
{
    Menu_Draw_Clear(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
    
    // 获取上一个节点
    if(menu_state.selected->prev != NULL)
        menu_state.selected = menu_state.selected->prev;
    else if(LCD_Get_BrotherCount(menu_state.selected) > (LCD_H / LCD_FONT_W))  
	{
	menu_state.selected = LCD_Get_EndNode(menu_state.top);
	}
  
    //对节点进行操作
    if((menu_state.cur_coopr.y + LCD_FONT_W) >= LCD_FONT_W*2)
    {
        menu_state.cur_coopr.y -= LCD_FONT_W;
        Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
    }
    else if(LCD_Get_BrotherCount(menu_state.selected) > (LCD_H / LCD_FONT_W)) 
    {   
        menu_state.showtop = menu_state.showtop->prev;
        if(menu_state.showtop == NULL)
            menu_state.showtop = LCD_Get_EndNode(menu_state.selected);
        lcd_menu_show(menu_state.showtop);
    }
    Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
}

/**
 * @brief 进入子菜单
 * 
 * @param 1 无
 * @return 无
 */
static void LCD_Menu_Access_SonOpation(void *param)
{
    if(menu_state.selected->child != NULL)
    {
        LCD_Clear(BG_COLOR);
        menu_state.parent = menu_state.selected;
        menu_state.selected = menu_state.selected->child;
        menu_state.top = LCD_Get_TopNode(menu_state.selected);
        menu_state.showtop = menu_state.top;
        menu_state.cur_coopr.x = 0;
        menu_state.cur_coopr.y = LCD_INTERVAL;
        lcd_menu_show(menu_state.selected);
        Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
    }
}

/**
 * @brief 回到父菜单
 * 
 * @param 1 无
 * @return 无
 */
static void LCD_Menu_Access_FatherOpation()
{
    if(menu_state.parent != NULL)
    {
        LCD_Clear(BG_COLOR);
        menu_state.selected = LCD_Get_TopNode( menu_state.parent);
        menu_state.parent = menu_state.selected->parent;
        menu_state.top = LCD_Get_TopNode(menu_state.selected);
        menu_state.showtop = menu_state.top;
        menu_state.cur_coopr.x = 0;
        menu_state.cur_coopr.y = LCD_INTERVAL;
        lcd_menu_show(menu_state.selected);
        Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
    }
}

/**
 * @brief 开启当前节点对应的函数
 * 
 * @param 1 无 
 * @return 无
 */
static void LCD_Menu_Access_FunctionOpation(void *param)
{
    if(menu_state.selected->action != NULL)
        menu_state.selected->action(param);
}


/**
 * @brief 显示LCD的对象
 * 
 * @param 1 LCD对象
 * @return 无
 */
void lcd_menu_show(MENU_ITEM *menu)
{
    if (!menu) return;
    MENU_ITEM *cur_node = menu;
    uint8_t num = 0;
    if(LCD_Get_BrotherCount(menu) <= (LCD_H / LCD_FONT_W))
    {
        while (cur_node)
        {
            LCD_ShowString(0, num + LCD_INTERVAL, (uint8_t *)cur_node->name,RED,WHITE,LCD_FONT,0);
            cur_node = cur_node->next;
            num += LCD_FONT_W;
        }
        
    }
    else {

        while (num + LCD_FONT_W <= LCD_H)
        {
            LCD_ShowString(0, num + LCD_INTERVAL, (uint8_t *)cur_node->name,RED,WHITE,LCD_FONT,0);
            cur_node = cur_node->next;
            if(cur_node == NULL)
                cur_node = LCD_Get_TopNode(menu);
            num += LCD_FONT_W;
        }
    }
}

static uint8_t LCD_Menu_Set_Brother_ShowName(MENU_ITEM *menu,const char *find_name,const char*showname)
{
    if(menu == NULL)return 1;
    MENU_ITEM *node = menu;
	node = LCD_Get_TopNode(node);
    while (node)
    {
        if(strcmp(node->findname,find_name) == 0)
        {
            strcpy((char*)node->name,showname);
            return 0;
        }
        node = node->next;
    }
    return 2;
}

/********************************************************系统函数区结束********************************************************/

/********************************************************用户逻辑区开始********************************************************/


/**
 * @brief 获取输入值
 * 
 * @param 1 NULL
 * @return NULL
 */
void Get_Input_Value(void)
{
	uint8_t a;
    if(Key_State[0] == KEY_CLICK)
    {
        Key_State[0] = KEY_NONE;
        LCD_Menu_Access_NextOpation();
	
    }
    if(Key_State[1] == KEY_CLICK)
    {
        Key_State[1] = KEY_NONE;
        symbol = 1;
        LCD_Menu_Access_FunctionOpation(NULL);
		//LCD_Menu_Access_PrevOpation();
    }
    if(Key_State[2] == KEY_CLICK)
    {
        Key_State[2] = KEY_NONE;
        symbol = -1;							       
        LCD_Menu_Access_FunctionOpation(NULL);
		//LCD_Menu_Access_PrevOpation();
    }
    
    if(Key_State[0] == KEY_PRESS)
    {
        Key_State[0] = KEY_NONE;
        symbol = 1;
        LCD_Menu_Access_FunctionOpation(NULL);
    }
    if(Key_State[1] == KEY_PRESS)
    {
        Key_State[1] = KEY_NONE;
        LCD_Menu_Access_FatherOpation();
    }
}





/**
 * @brief 菜单初始化
 * 
 * @param 1 无
 * @return 无
 */
void lcd_Menu_init(void)
{
    MENU_ITEM * menu_root = NULL;
    menu_root = lcd_menu_create("Menu_Root", NULL,NULL);
    MENU_ITEM *menu_view = lcd_lcd_menu_create_child(menu_root, "View_Property",LCD_Menu_Access_SonOpation,NULL);
    MENU_ITEM *menu_setting = lcd_lcd_menu_create_brother(menu_view, "Setting",LCD_Menu_Access_SonOpation,NULL);

    MENU_ITEM *menu_view_son = lcd_lcd_menu_create_child(menu_view, "Temperature",NULL,"Temperature");
	lcd_lcd_menu_create_brother(menu_view_son, "Air_Quality",NULL,"Air_Quality");
    lcd_lcd_menu_create_brother(menu_view_son, "Air_Pressure",NULL,"Air_Pressure");
    lcd_lcd_menu_create_brother(menu_view_son, "Longitude",NULL,"Longitude");
    lcd_lcd_menu_create_brother(menu_view_son, "Latitude",NULL,"Latitude");
    lcd_lcd_menu_create_brother(menu_view_son, "Humidity",NULL,"Humidity");

    MENU_ITEM * menu_curstate= menu_view;
    /*初始状态*/
	menu_state.parent = menu_curstate;
    menu_state.top = menu_curstate->child;
    menu_state.selected = menu_curstate->child;
    menu_state.showtop = menu_curstate->child;
    menu_state.cur_coopr.x = 0;
    menu_state.cur_coopr.y = LCD_INTERVAL;
    
    lcd_menu_show(menu_state.selected);
    Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
}

extern QueueHandle_t xSHT30Queue;
extern QueueHandle_t xBMP280Queue;
extern QueueHandle_t xQueue_Mq_XXX;

void LCD_ShowTask(void *param)
{   
    struct SHT30 sht30_val;
    uint16_t bmp280_val;
	struct MQ_XXX mqvalue;
    for(;;){
        uint8_t *buf = ram_malloc(20);
		Get_Input_Value();
		lcd_menu_show(menu_state.showtop);
		Menu_Draw_Select(menu_state.selected,menu_state.cur_coopr.x,menu_state.cur_coopr.y);
        
        if (xQueueReceive(xSHT30Queue, &sht30_val, 0) == pdPASS) 
        {
            sprintf((char *)buf, "Temperature:%02dC",sht30_val.temperature);
            LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Temperature",(const char*)buf);
            sprintf((char *)buf, "Humidity:%02d%%",sht30_val.humidity);
            LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Humidity",(const char*)buf);
        }
        if (xQueueReceive(xBMP280Queue, &bmp280_val, 0) == pdPASS)
        {
            sprintf((char *)buf, "Air_Pressure:%04dPa",bmp280_val);
            LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Air_Pressure",(const char*)buf);
        }
		if (xQueueReceive(xQueue_Mq_XXX, &mqvalue, 0) == pdPASS)
        {
            sprintf((char *)buf, "Air_Quality:%.2fppm    ",mqvalue.mq_135);
            LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Air_Quality",(const char*)buf);
        }
		
		
		
        LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Longitude","Longitude=117.508694");
        LCD_Menu_Set_Brother_ShowName(menu_state.selected,"Latitude","Latitude=36.665682");


        ram_free(buf);
		vTaskDelay(100);
    }
}

/********************************************************用户逻辑区结束********************************************************/