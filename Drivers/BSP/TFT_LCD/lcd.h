#ifndef __LCD_H
#define __LCD_H 

#include "main.h"


//----------------OLED端口定义----------------- 
/***************根据自己需求更改****************/

/*记得开时钟*/
#define SPI1_CLK_ENABLE()				RCC->APB2ENR |= RCC_APB2ENR_SPI1EN
#define SPI1_GPIO_CLK_ENABLE() 			do{										\
											RCC->APB2ENR |= RCC_APB2ENR_IOPAEN; \
											RCC->APB2ENR |= RCC_APB2ENR_IOPBEN; \
											}while(0)

/*硬件的SPI端口 不允许修改 如果用软件SPI不需要改他*/
#define SPI1_MOSI_GPIO_PORT				GPIOA
#define SPI1_SCK_GPIO_PORT 				GPIOA
#define SPI1_MOSI_GPIO_PIN				GPIO_PIN_7
#define SPI1_SCK_GPIO_PIN 				GPIO_PIN_5

/*软件的SPI端口 允许修改*/
#define LCD_SCL_GPIO_PORT				GPIOA
#define LCD_SCL_GPIO_PIN				GPIO_PIN_5
#define LCD_SDA_GPIO_PORT				GPIOA
#define LCD_SDA_GPIO_PIN 				GPIO_PIN_7
				
/*软件和硬件共用的SPI端口 允许修改*/
#define LCD_RST_GPIO_PORT				GPIOB
#define LCD_RST_GPIO_PIN				GPIO_PIN_0
				
#define LCD_DC_GPIO_PORT				GPIOB
#define LCD_DC_GPIO_PIN					GPIO_PIN_1
				
#define LCD_CS_GPIO_PORT				GPIOA
#define LCD_CS_GPIO_PIN					GPIO_PIN_4

#define LCD_BLK_GPIO_PORT				GPIOA
#define LCD_BLK_GPIO_PIN				GPIO_PIN_6

#define  u16 uint16_t
#define  u32 uint32_t
#define  u8  uint8_t

/*********************END**********************/
// #define LCD_SCLK_Clr() HAL_GPIO_WritePin(LCD_SCL_GPIO_PORT,LCD_SCL_GPIO_PIN,0);
// #define LCD_SCLK_Set() HAL_GPIO_WritePin(LCD_SCL_GPIO_PORT,LCD_SCL_GPIO_PIN,1);

// #define LCD_MOSI_Clr()  HAL_GPIO_WritePin(LCD_SDA_GPIO_PORT,LCD_SDA_GPIO_PIN,0)//SDA=MOSI
// #define LCD_MOSI_Set()  HAL_GPIO_WritePin(LCD_SDA_GPIO_PORT,LCD_SDA_GPIO_PIN,1)

// #define LCD_DC_Clr()    HAL_GPIO_WritePin(LCD_DC_GPIO_PORT,LCD_DC_GPIO_PIN,0)//DC
// #define LCD_DC_Set()    HAL_GPIO_WritePin(LCD_DC_GPIO_PORT,LCD_DC_GPIO_PIN,1)


//// SCLK
#define LCD_SCLK_Clr()  (LCD_SCL_GPIO_PORT->ODR &= ~LCD_SCL_GPIO_PIN);
#define LCD_SCLK_Set()  (LCD_SCL_GPIO_PORT->ODR |=  LCD_SCL_GPIO_PIN);

// MOSI
#define LCD_MOSI_Clr()  (LCD_SDA_GPIO_PORT->ODR &= ~LCD_SDA_GPIO_PIN)
#define LCD_MOSI_Set()  (LCD_SDA_GPIO_PORT->ODR |=  LCD_SDA_GPIO_PIN)

// DC
#define LCD_DC_Clr()    (LCD_DC_GPIO_PORT->ODR &= ~LCD_DC_GPIO_PIN)
#define LCD_DC_Set()    (LCD_DC_GPIO_PORT->ODR |=  LCD_DC_GPIO_PIN)

 #define LCD_RES_Clr()   HAL_GPIO_WritePin(LCD_RST_GPIO_PORT,LCD_RST_GPIO_PIN,0)//RES
 #define LCD_RES_Set()   HAL_GPIO_WritePin(LCD_RST_GPIO_PORT,LCD_RST_GPIO_PIN,1)
 		     
#define LCD_CS_Clr()    HAL_GPIO_WritePin(LCD_CS_GPIO_PORT,LCD_CS_GPIO_PIN,0)//CS
#define LCD_CS_Set()    HAL_GPIO_WritePin(LCD_CS_GPIO_PORT,LCD_CS_GPIO_PIN,1)

#define LCD_BLK_Clr()   HAL_GPIO_WritePin(LCD_BLK_GPIO_PORT,LCD_BLK_GPIO_PIN,0)//BLK
#define LCD_BLK_Set()   HAL_GPIO_WritePin(LCD_BLK_GPIO_PORT,LCD_BLK_GPIO_PIN,1)


#define USE_HORIZONTAL 2  //设置横屏或者竖屏显示 0或1为竖屏 2或3为横屏


#if USE_HORIZONTAL==0||USE_HORIZONTAL==1
#define LCD_W 128
#define LCD_H 160

#else
#define LCD_W 160
#define LCD_H 128
#endif

//画笔颜色
#define WHITE         	 0xFFFF
#define BLACK         	 0x0000	  
#define BLUE           	 0x001F  
#define BRED             0XF81F
#define GRED 			       0XFFE0
#define GBLUE			       0X07FF
#define RED           	 0xF800
#define MAGENTA       	 0xF81F
#define GREEN         	 0x07E0
#define CYAN          	 0x7FFF
#define YELLOW        	 0xFFE0
#define BROWN 			     0XBC40 //棕色
#define BRRED 			     0XFC07 //棕红色
#define GRAY  			     0X8430 //灰色
#define DARKBLUE      	 0X01CF	//深蓝色
#define LIGHTBLUE      	 0X7D7C	//浅蓝色  
#define GRAYBLUE       	 0X5458 //灰蓝色
#define LIGHTGREEN     	 0X841F //浅绿色
#define LGRAY 			     0XC618 //浅灰色(PANNEL),窗体背景色
#define LGRAYBLUE        0XA651 //浅灰蓝色(中间层颜色)
#define LBBLUE           0X2B12 //浅棕蓝色(选择条目的反色)

#define BG_COLOR 	WHITE

void LCD_Init(void);//LCD初始化
void LCD_Fill(u16 xsta,u16 ysta,u16 xend,u16 yend,u16 color);//指定区域填充颜色
void LCD_DrawPoint(u16 x,u16 y,u16 color);//在指定位置画一个点
void LCD_DrawLine(u16 x1,u16 y1,u16 x2,u16 y2,u16 color);//在指定位置画一条线
void LCD_DrawRectangle(u16 x1, u16 y1, u16 x2, u16 y2,u16 color);//在指定位置画一个矩形
void Draw_Circle(u16 x0,u16 y0,u8 r,u16 color);//在指定位置画一个圆

void LCD_ShowChinese(u16 x,u16 y,u8 *s,u16 fc,u16 bc,u8 sizey,u8 mode);//显示汉字串
void LCD_ShowChinese12x12(u16 x,u16 y,u8 *s,u16 fc,u16 bc,u8 sizey,u8 mode);//显示单个12x12汉字
void LCD_ShowChinese16x16(u16 x,u16 y,u8 *s,u16 fc,u16 bc,u8 sizey,u8 mode);//显示单个16x16汉字
void LCD_ShowChinese24x24(u16 x,u16 y,u8 *s,u16 fc,u16 bc,u8 sizey,u8 mode);//显示单个24x24汉字
void LCD_ShowChinese32x32(u16 x,u16 y,u8 *s,u16 fc,u16 bc,u8 sizey,u8 mode);//显示单个32x32汉字

void LCD_ShowChar(u16 x,u16 y,u8 num,u16 fc,u16 bc,u8 sizey,u8 mode);//显示一个字符
void LCD_ShowString(u16 x,u16 y,const u8 *p,u16 fc,u16 bc,u8 sizey,u8 mode);//显示字符串
u32 mypow(u8 m,u8 n);//求幂
void LCD_ShowIntNum(u16 x,u16 y,u16 num,u8 len,u16 fc,u16 bc,u8 sizey);//显示整数变量
void LCD_ShowFloatNum1(u16 x,u16 y,float num,u8 len,u16 fc,u16 bc,u8 sizey);//显示两位小数变量
void LCD_Clear(uint16_t color);
void LCD_ShowPicture(u16 x,u16 y,u16 length,u16 width,const u8 pic[]);//显示图片
void LCD_WR_DATA(u16 dat);

uint16_t size_x(uint8_t x);
uint16_t size_y(uint8_t y);



#endif

